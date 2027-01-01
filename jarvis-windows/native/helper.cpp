// Assistant système de JARVIS : actions Windows que l'application ne peut pas faire seule.
// Une ligne reçue = une commande « id \t commande \t arguments… », une ligne rendue = « id \t ok|err \t texte ».
// N'écoute que son entrée standard et s'arrête avec l'application.
#include <windows.h>
#include <initguid.h>
#include <mmdeviceapi.h>
#include <endpointvolume.h>
#include <audiopolicy.h>
#include <physicalmonitorenumerationapi.h>
#include <highlevelmonitorconfigurationapi.h>
#include <powrprof.h>
#include <psapi.h>
#include <shellapi.h>
#include <shlobj.h>
#include <shlwapi.h>
#include <wbemidl.h>
#include <algorithm>
#include <cstdio>
#include <fcntl.h>
#include <io.h>
#include <map>
#include <set>
#include <stdexcept>
#include <string>
#include <vector>

using std::string; using std::wstring; using std::vector;
static const GUID ENUM_ITEMS = {0x94f60519, 0x2850, 0x4924, {0xaa, 0x5a, 0xd1, 0x5e, 0x84, 0x86, 0x80, 0x39}}; // BHID_EnumItems
struct Fail : std::runtime_error { using runtime_error::runtime_error; };

static wstring wide(const string& s) { int n = MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), nullptr, 0); wstring w(n, 0); MultiByteToWideChar(CP_UTF8, 0, s.data(), (int)s.size(), &w[0], n); return w; }
static string utf8(const wstring& w) { int n = WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), nullptr, 0, nullptr, nullptr); string s(n, 0); WideCharToMultiByte(CP_UTF8, 0, w.data(), (int)w.size(), &s[0], n, nullptr, nullptr); return s; }
static string escape(const string& s) { string o; for (char c : s) { if (c == '\\') o += "\\\\"; else if (c == '\n') o += "\\n"; else if (c == '\t') o += "\\t"; else if (c != '\r') o += c; } return o; }
static string unescape(const string& s) { string o; for (size_t i = 0; i < s.size(); i++) { if (s[i] == '\\' && i + 1 < s.size()) { char c = s[++i]; o += c == 'n' ? '\n' : c == 't' ? '\t' : c; } else o += s[i]; } return o; }
static void check(HRESULT hr, const char* what) { if (FAILED(hr)) { char b[160]; snprintf(b, sizeof b, "%s (code 0x%08lX)", what, (unsigned long)hr); throw Fail(b); } }

template <class T> struct Com {
  T* p = nullptr;
  Com() = default; Com(const Com&) = delete; Com& operator=(const Com&) = delete;
  ~Com() { if (p) p->Release(); }
  T** out() { if (p) { p->Release(); p = nullptr; } return &p; }
  void** outv() { return (void**)out(); }
  T* operator->() { return p; }
};

static wstring exeOf(DWORD pid) {
  HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
  if (!h) return L"";
  wchar_t path[1024]; DWORD n = 1024;
  wstring r = QueryFullProcessImageNameW(h, 0, path, &n) ? wstring(path, n) : L"";
  CloseHandle(h);
  return r;
}
static wstring nameOf(DWORD pid) { wstring p = exeOf(pid); size_t i = p.find_last_of(L"\\/"); p = i == wstring::npos ? p : p.substr(i + 1); if (p.size() > 4 && !_wcsicmp(p.c_str() + p.size() - 4, L".exe")) p.resize(p.size() - 4); return p; }

// --- Son --------------------------------------------------------------------------

static void defaultOutput(Com<IMMDevice>& dev) {
  Com<IMMDeviceEnumerator> e;
  check(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL, __uuidof(IMMDeviceEnumerator), e.outv()), "Son indisponible");
  check(e->GetDefaultAudioEndpoint(eRender, eMultimedia, dev.out()), "Aucune sortie audio");
}
static void endpoint(Com<IAudioEndpointVolume>& v) { Com<IMMDevice> d; defaultOutput(d); check(d->Activate(__uuidof(IAudioEndpointVolume), CLSCTX_ALL, nullptr, v.outv()), "Volume inaccessible"); }

static string volumeState() {
  Com<IAudioEndpointVolume> v; endpoint(v);
  float f = 0; BOOL m = FALSE;
  check(v->GetMasterVolumeLevelScalar(&f), "Volume illisible"); v->GetMute(&m);
  return std::to_string((int)(f * 100 + 0.5f)) + "\t" + (m ? "1" : "0");
}

// Volumes baissés pendant que JARVIS écoute, remis ensuite à l'identique.
struct Ducked { ISimpleAudioVolume* volume; float before, lowered; };
static vector<Ducked> ducked;
static void unduck() {
  for (auto& d : ducked) {
    float now = 0;
    // Si l'utilisateur a changé ce volume entre-temps, son réglage est gardé.
    if (SUCCEEDED(d.volume->GetMasterVolume(&now)) && now > d.lowered - 0.01f && now < d.lowered + 0.01f) d.volume->SetMasterVolume(d.before, nullptr);
    d.volume->Release();
  }
  ducked.clear();
}
static void duck(const wstring& ownExe) {
  if (!ducked.empty()) return;
  Com<IMMDevice> d; defaultOutput(d);
  Com<IAudioSessionManager2> m; check(d->Activate(__uuidof(IAudioSessionManager2), CLSCTX_ALL, nullptr, m.outv()), "Sessions audio inaccessibles");
  Com<IAudioSessionEnumerator> e; check(m->GetSessionEnumerator(e.out()), "Sessions audio illisibles");
  int n = 0; e->GetCount(&n);
  for (int i = 0; i < n; i++) {
    Com<IAudioSessionControl> c; if (FAILED(e->GetSession(i, c.out()))) continue;
    Com<IAudioSessionControl2> c2; if (FAILED(c->QueryInterface(__uuidof(IAudioSessionControl2), c2.outv()))) continue;
    AudioSessionState st; if (FAILED(c->GetState(&st)) || st != AudioSessionStateActive) continue;
    DWORD pid = 0; c2->GetProcessId(&pid);
    if (pid && !_wcsicmp(exeOf(pid).c_str(), ownExe.c_str())) continue;
    ISimpleAudioVolume* v = nullptr; if (FAILED(c->QueryInterface(__uuidof(ISimpleAudioVolume), (void**)&v))) continue;
    float before = 0;
    if (FAILED(v->GetMasterVolume(&before)) || before < 0.05f) { v->Release(); continue; }
    float low = before * 0.25f;
    if (SUCCEEDED(v->SetMasterVolume(low, nullptr))) ducked.push_back({v, before, low}); else v->Release();
  }
}

// --- Clavier ------------------------------------------------------------------------

static void press(vector<WORD> keys) {
  vector<INPUT> in;
  for (WORD k : keys) { INPUT i{}; i.type = INPUT_KEYBOARD; i.ki.wVk = k; in.push_back(i); }
  for (size_t j = keys.size(); j-- > 0;) { INPUT i{}; i.type = INPUT_KEYBOARD; i.ki.wVk = keys[j]; i.ki.dwFlags = KEYEVENTF_KEYUP; in.push_back(i); }
  if (SendInput((UINT)in.size(), in.data(), sizeof(INPUT)) != in.size()) throw Fail("Windows a refusé la touche (l'application active est peut-être lancée en administrateur)");
}
static void type(const wstring& text) {
  for (size_t at = 0; at < text.size(); at += 40) {
    vector<INPUT> in;
    for (wchar_t c : text.substr(at, 40)) {
      INPUT i{}; i.type = INPUT_KEYBOARD;
      if (c == L'\n') i.ki.wVk = VK_RETURN; else { i.ki.wScan = c; i.ki.dwFlags = KEYEVENTF_UNICODE; }
      in.push_back(i); i.ki.dwFlags |= KEYEVENTF_KEYUP; in.push_back(i);
    }
    if (SendInput((UINT)in.size(), in.data(), sizeof(INPUT)) != in.size()) throw Fail("Windows a refusé la saisie dans cette application");
    Sleep(15);
  }
}

// --- Fenêtres --------------------------------------------------------------------------

struct Win { HWND h; DWORD pid; wstring title, app; };
static BOOL CALLBACK collect(HWND h, LPARAM p) {
  if (!IsWindowVisible(h) || GetWindow(h, GW_OWNER)) return TRUE;
  if (GetWindowLongW(h, GWL_EXSTYLE) & WS_EX_TOOLWINDOW) return TRUE;
  BOOL cloaked = FALSE;
  static auto attr = (HRESULT(WINAPI*)(HWND, DWORD, PVOID, DWORD))(void*)GetProcAddress(LoadLibraryW(L"dwmapi.dll"), "DwmGetWindowAttribute");
  if (attr && SUCCEEDED(attr(h, 14 /* DWMWA_CLOAKED */, &cloaked, sizeof cloaked)) && cloaked) return TRUE;
  wchar_t t[512]; int n = GetWindowTextW(h, t, 512);
  if (!n) return TRUE;
  Win w{h, 0, wstring(t, n), L""}; GetWindowThreadProcessId(h, &w.pid);
  if (w.title == L"Program Manager") return TRUE;
  w.app = nameOf(w.pid);
  ((vector<Win>*)p)->push_back(w);
  return TRUE;
}
static vector<Win> windows() { vector<Win> v; EnumWindows(collect, (LPARAM)&v); return v; }
static HWND handle(const string& s) { HWND h = (HWND)(intptr_t)_strtoui64(s.c_str(), nullptr, 10); if (!IsWindow(h)) throw Fail("Cette fenêtre n'existe plus"); return h; }

// --- Luminosité ---------------------------------------------------------------------------

static BOOL CALLBACK monitors(HMONITOR m, HDC, LPRECT, LPARAM p) { ((vector<HMONITOR>*)p)->push_back(m); return TRUE; }

/** Écran intégré d'un portable, par WMI. Renvoie false s'il n'y en a pas. */
static bool panelBrightness(int level, int& current) {
  Com<IWbemLocator> loc; if (FAILED(CoCreateInstance(CLSID_WbemLocator, nullptr, CLSCTX_INPROC_SERVER, IID_IWbemLocator, loc.outv()))) return false;
  BSTR ns = SysAllocString(L"ROOT\\WMI"); Com<IWbemServices> svc;
  HRESULT hr = loc->ConnectServer(ns, nullptr, nullptr, nullptr, 0, nullptr, nullptr, svc.out()); SysFreeString(ns);
  if (FAILED(hr)) return false;
  CoSetProxyBlanket(svc.p, RPC_C_AUTHN_WINNT, RPC_C_AUTHZ_NONE, nullptr, RPC_C_AUTHN_LEVEL_CALL, RPC_C_IMP_LEVEL_IMPERSONATE, nullptr, EOAC_NONE);
  auto first = [&](const wchar_t* query, Com<IWbemClassObject>& obj) {
    BSTR wql = SysAllocString(L"WQL"), q = SysAllocString(query); Com<IEnumWbemClassObject> e;
    HRESULT r = svc->ExecQuery(wql, q, WBEM_FLAG_FORWARD_ONLY | WBEM_FLAG_RETURN_IMMEDIATELY, nullptr, e.out()); SysFreeString(wql); SysFreeString(q);
    ULONG n = 0; return SUCCEEDED(r) && e->Next(3000, 1, obj.out(), &n) == S_OK && n == 1;
  };
  Com<IWbemClassObject> now; if (!first(L"SELECT CurrentBrightness FROM WmiMonitorBrightness WHERE Active=TRUE", now)) return false;
  VARIANT v; VariantInit(&v); now->Get(L"CurrentBrightness", 0, &v, nullptr, nullptr); current = v.vt == VT_UI1 ? v.bVal : v.lVal; VariantClear(&v);
  if (level < 0) return true;
  Com<IWbemClassObject> inst; if (!first(L"SELECT * FROM WmiMonitorBrightnessMethods WHERE Active=TRUE", inst)) return false;
  VariantInit(&v); if (FAILED(inst->Get(L"__PATH", 0, &v, nullptr, nullptr)) || v.vt != VT_BSTR) return false;
  BSTR path = SysAllocString(v.bstrVal); VariantClear(&v);
  BSTR cls = SysAllocString(L"WmiMonitorBrightnessMethods"), met = SysAllocString(L"WmiSetBrightness");
  Com<IWbemClassObject> c, sig, in; bool ok = false;
  if (SUCCEEDED(svc->GetObject(cls, 0, nullptr, c.out(), nullptr)) && SUCCEEDED(c->GetMethod(met, 0, sig.out(), nullptr)) && SUCCEEDED(sig->SpawnInstance(0, in.out()))) {
    VARIANT t; VariantInit(&t); t.vt = VT_I4; t.lVal = 1; in->Put(L"Timeout", 0, &t, 0);
    VARIANT b; VariantInit(&b); b.vt = VT_UI1; b.bVal = (BYTE)level; in->Put(L"Brightness", 0, &b, 0);
    ok = SUCCEEDED(svc->ExecMethod(path, met, 0, nullptr, in.p, nullptr, nullptr));
  }
  SysFreeString(path); SysFreeString(cls); SysFreeString(met);
  if (ok) current = level;
  return ok;
}

/** level < 0 : lecture seule. */
static string brightness(int level) {
  int found = -1, current = -1;
  if (panelBrightness(level, current)) found = current;
  vector<HMONITOR> ms; EnumDisplayMonitors(nullptr, nullptr, monitors, (LPARAM)&ms);
  for (HMONITOR m : ms) {
    DWORD n = 0; if (!GetNumberOfPhysicalMonitorsFromHMONITOR(m, &n) || !n) continue;
    vector<PHYSICAL_MONITOR> p(n); if (!GetPhysicalMonitorsFromHMONITOR(m, n, p.data())) continue;
    for (auto& x : p) {
      DWORD lo = 0, cur = 0, hi = 0;
      if (GetMonitorBrightness(x.hPhysicalMonitor, &lo, &cur, &hi) && hi > lo) {
        if (level >= 0) { if (SetMonitorBrightness(x.hPhysicalMonitor, lo + (hi - lo) * level / 100)) found = level; }
        else if (found < 0) found = (int)((cur - lo) * 100 / (hi - lo));
      }
    }
    DestroyPhysicalMonitors(n, p.data());
  }
  if (found < 0) throw Fail("Aucun écran ne permet de régler sa luminosité depuis Windows");
  return std::to_string(found);
}

// --- Applications du menu Démarrer -----------------------------------------------------------

static string applications() {
  Com<IShellItem> folder; check(SHCreateItemFromParsingName(L"shell:AppsFolder", nullptr, IID_IShellItem, folder.outv()), "Liste des applications inaccessible");
  Com<IEnumShellItems> e; check(folder->BindToHandler(nullptr, ENUM_ITEMS, IID_IEnumShellItems, e.outv()), "Liste des applications illisible");
  string out;
  for (;;) {
    Com<IShellItem> it; ULONG n = 0;
    if (e->Next(1, it.out(), &n) != S_OK || !n) break;
    LPWSTR name = nullptr, id = nullptr;
    if (SUCCEEDED(it->GetDisplayName(SIGDN_NORMALDISPLAY, &name)) && SUCCEEDED(it->GetDisplayName(SIGDN_PARENTRELATIVEPARSING, &id))) out += escape(utf8(name)) + "\\t" + escape(utf8(id)) + "\\n";
    CoTaskMemFree(name); CoTaskMemFree(id);
  }
  return out;
}

// --- Commandes --------------------------------------------------------------------------------

/** Le texte renvoyé est déjà échappé (tabulations et retours à la ligne). */
static string run(const vector<string>& a) {
  auto arg = [&](size_t i) -> const string& { if (i >= a.size()) throw Fail("Argument manquant"); return a[i]; };
  auto num = [&](size_t i, int lo, int hi) { return std::max(lo, std::min(hi, atoi(arg(i).c_str()))); };
  const string& c = a[0];
  if (c == "volume.get") return escape(volumeState());
  if (c == "volume.set") { Com<IAudioEndpointVolume> v; endpoint(v); int n = num(1, 0, 100); check(v->SetMasterVolumeLevelScalar(n / 100.f, nullptr), "Volume refusé"); v->SetMute(n == 0, nullptr); return escape(volumeState()); }
  if (c == "volume.mute") { Com<IAudioEndpointVolume> v; endpoint(v); check(v->SetMute(arg(1) == "1", nullptr), "Volume refusé"); return escape(volumeState()); }
  if (c == "duck") { duck(wide(arg(1))); return std::to_string(ducked.size()); }
  if (c == "unduck") { unduck(); return ""; }
  if (c == "media") {
    static const std::map<string, WORD> keys{{"toggle", VK_MEDIA_PLAY_PAUSE}, {"next", VK_MEDIA_NEXT_TRACK}, {"previous", VK_MEDIA_PREV_TRACK}, {"stop", VK_MEDIA_STOP}};
    auto k = keys.find(arg(1)); if (k == keys.end()) throw Fail("Commande inconnue"); press({k->second}); return "";
  }
  if (c == "brightness.get") return brightness(-1);
  if (c == "brightness.set") return brightness(num(1, 0, 100));
  if (c == "lock") { if (!LockWorkStation()) throw Fail("Windows a refusé le verrouillage"); return ""; }
  if (c == "sleep") { if (!SetSuspendState(FALSE, FALSE, FALSE)) throw Fail("Windows a refusé la mise en veille"); return ""; }
  if (c == "screen.off") { SendNotifyMessageW(HWND_BROADCAST, WM_SYSCOMMAND, SC_MONITORPOWER, 2); return ""; }
  if (c == "desktop") { press({VK_LWIN, 'D'}); return ""; }
  if (c == "type") { type(wide(arg(1))); return ""; }
  if (c == "windows") {
    HWND front = GetForegroundWindow(); string out;
    for (auto& w : windows()) out += std::to_string((unsigned long long)(intptr_t)w.h) + "\\t" + escape(utf8(w.app)) + "\\t" + (w.h == front ? "1" : "0") + "\\t" + escape(utf8(w.title)) + "\\n";
    return out;
  }
  if (c == "window.close") { if (!PostMessageW(handle(arg(1)), WM_CLOSE, 0, 0)) throw Fail("Windows a refusé la fermeture"); return ""; }
  if (c == "window.exists") return IsWindow((HWND)(intptr_t)_strtoui64(arg(1).c_str(), nullptr, 10)) ? "1" : "0";
  if (c == "window.minimize") { ShowWindowAsync(handle(arg(1)), SW_MINIMIZE); return ""; }
  if (c == "window.maximize") { ShowWindowAsync(handle(arg(1)), SW_MAXIMIZE); return ""; }
  if (c == "window.focus") {
    HWND h = handle(arg(1)); if (IsIconic(h)) ShowWindow(h, SW_RESTORE);
    // Windows n'accorde le premier plan qu'après une action au clavier.
    press({VK_MENU}); SetForegroundWindow(h); Sleep(150);
    if (GetForegroundWindow() != h) throw Fail("Windows n'a pas laissé passer cette fenêtre au premier plan");
    return "";
  }
  if (c == "processes") {
    vector<DWORD> ids(4096); DWORD n = 0; if (!EnumProcesses(ids.data(), (DWORD)(ids.size() * 4), &n)) throw Fail("Liste des programmes illisible");
    std::map<wstring, unsigned long long> mem;
    for (DWORD i = 0; i < n / 4; i++) {
      HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, ids[i]); if (!h) continue;
      PROCESS_MEMORY_COUNTERS pm{}; if (GetProcessMemoryInfo(h, &pm, sizeof pm)) { wstring name = nameOf(ids[i]); if (!name.empty()) mem[name] += pm.WorkingSetSize; }
      CloseHandle(h);
    }
    vector<std::pair<unsigned long long, wstring>> v; for (auto& p : mem) v.push_back({p.second, p.first}); std::sort(v.rbegin(), v.rend());
    string out; for (size_t i = 0; i < v.size() && i < 8; i++) out += escape(utf8(v[i].second)) + "\\t" + std::to_string(v[i].first / 1048576) + "\\n";
    return out;
  }
  if (c == "battery") { SYSTEM_POWER_STATUS s; if (!GetSystemPowerStatus(&s) || s.BatteryFlag & 128 || s.BatteryLifePercent > 100) return ""; return escape(std::to_string(s.BatteryLifePercent) + "\t" + (s.ACLineStatus == 1 ? "1" : "0")); }
  if (c == "trash.empty") {
    SHQUERYRBINFO q{}; q.cbSize = sizeof q; if (SUCCEEDED(SHQueryRecycleBinW(nullptr, &q)) && q.i64NumItems == 0) throw Fail("La corbeille est déjà vide");
    check(SHEmptyRecycleBinW(nullptr, nullptr, SHERB_NOCONFIRMATION | SHERB_NOPROGRESSUI | SHERB_NOSOUND), "La corbeille n'a pas pu être vidée"); return std::to_string((long long)q.i64NumItems);
  }
  if (c == "apps") return applications();
  if (c == "app.launch") {
    wstring target = L"shell:AppsFolder\\" + wide(arg(1));
    INT_PTR r = (INT_PTR)ShellExecuteW(nullptr, L"open", target.c_str(), nullptr, nullptr, SW_SHOWNORMAL);
    if (r <= 32) throw Fail("Windows n'a pas pu lancer cette application");
    return "";
  }
  throw Fail("Commande inconnue");
}

/** Les fonctions de l'explorateur exigent leur propre fil, d'un autre type que le fil principal. */
struct Job { const vector<string>* args; string out, error; bool ok; };
static DWORD WINAPI shellThread(LPVOID p) {
  Job& j = *(Job*)p;
  CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
  try { j.out = run(*j.args); j.ok = true; } catch (const std::exception& e) { j.error = e.what(); }
  CoUninitialize();
  return 0;
}
static string dispatch(const vector<string>& a) {
  if (a[0] != "apps" && a[0] != "app.launch" && a[0] != "trash.empty") return run(a);
  Job j{&a, "", "", false};
  HANDLE t = CreateThread(nullptr, 0, shellThread, &j, 0, nullptr);
  if (!t) throw Fail("Fil impossible à créer");
  WaitForSingleObject(t, INFINITE); CloseHandle(t);
  if (!j.ok) throw Fail(j.error);
  return j.out;
}

int main() {
  _setmode(_fileno(stdin), _O_BINARY); _setmode(_fileno(stdout), _O_BINARY);
  CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  CoInitializeSecurity(nullptr, -1, nullptr, nullptr, RPC_C_AUTHN_LEVEL_DEFAULT, RPC_C_IMP_LEVEL_IMPERSONATE, nullptr, EOAC_NONE, nullptr);
  string line; int ch;
  while ((ch = getchar()) != EOF) {
    if (ch != '\n') { if (ch != '\r') line += (char)ch; continue; }
    vector<string> parts; size_t at = 0;
    for (;;) { size_t t = line.find('\t', at); parts.push_back(unescape(line.substr(at, t == string::npos ? string::npos : t - at))); if (t == string::npos) break; at = t + 1; }
    line.clear();
    if (parts.size() < 2) continue;
    string id = parts[0], out; parts.erase(parts.begin());
    try { out = id + "\tok\t" + dispatch(parts) + "\n"; } catch (const std::exception& e) { out = id + "\terr\t" + escape(e.what()) + "\n"; }
    fwrite(out.data(), 1, out.size(), stdout); fflush(stdout);
  }
  unduck();
  CoUninitialize();
  return 0;
}
