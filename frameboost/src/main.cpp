// FrameBoost — programme principal : liste les fenetres / cartes, lance la generation d'images, parle a l'interface en JSON (stdout).
#include "capture.h"
#include "engine.h"
#include "pacing.h"
#include <dcomp.h>
#include <atomic>
#include <map>
int batch(const std::string& list, Quality q, bool warp); int selftest(bool warp, Quality q, const std::string& dump); int demo(int fps, double seconds, int W, int H);

static HWND rootOf(HWND w) { HWND r = GetAncestor(w, GA_ROOTOWNER); return r ? r : w; }
bool capturable(HWND w) {
  if (!IsWindowVisible(w) || IsIconic(w) || GetWindow(w, GW_OWNER) || GetWindowTextLengthW(w) == 0 || (GetWindowLongPtrW(w, GWL_EXSTYLE) & WS_EX_TOOLWINDOW)) return false;
  DWORD ck = 0; DwmGetWindowAttribute(w, DWMWA_CLOAKED, &ck, sizeof ck); if (ck || w == GetShellWindow()) return false; RECT r; GetClientRect(w, &r); return r.right >= 200 && r.bottom >= 150;
}
std::string exeOf(HWND w) { DWORD pid = 0; GetWindowThreadProcessId(w, &pid); wchar_t b[1024]; DWORD n = 1024; std::string s; if (HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid)) { if (QueryFullProcessImageNameW(h, 0, b, &n)) { std::wstring p(b, n); s = utf8(p.substr(p.find_last_of(L'\\') + 1)); } CloseHandle(h); } return s; }
std::string titleOf(HWND w) { wchar_t b[256]; int n = GetWindowTextW(w, b, 256); return utf8(std::wstring(b, n)); }
static BOOL CALLBACK enumWin(HWND w, LPARAM p) { DWORD pid; GetWindowThreadProcessId(w, &pid); if (pid != GetCurrentProcessId() && capturable(w)) ((std::vector<HWND>*)p)->push_back(w); return TRUE; }

static std::atomic<bool> g_quit{ false }; static HANDLE g_quitEv;
static DWORD WINAPI stdinThread(LPVOID) { char c; DWORD n; HANDLE h = GetStdHandle(STD_INPUT_HANDLE); while (ReadFile(h, &c, 1, &n, nullptr) && n) if (c == 'q') break; g_quit = true; SetEvent(g_quitEv); return 0; } // interface fermee = tube ferme = arret
static LRESULT CALLBACK ovProc(HWND w, UINT m, WPARAM a, LPARAM b) { if (m == WM_NCHITTEST) return HTTRANSPARENT; if (m == WM_MOUSEACTIVATE) return MA_NOACTIVATE; return DefWindowProcW(w, m, a, b); }

struct Opt { HWND hwnd = nullptr; bool foreground = false, osd = true, dedupe = false, always = false, warp = false; int mult = 2; std::string mode = "mix", gpu = "auto", quality = "balanced", dump; double duration = 0; };
static Quality qual(const std::string& s) { return s == "perf" ? Quality::Perf : s == "high" ? Quality::High : s == "tiny" ? Quality::Tiny : Quality::Balanced; }

/** Fenetre transparente aux clics, au premier plan, avec presentation DirectComposition (faible latence). */
class Overlay {
  ComPtr<IDXGISwapChain1> sc; ComPtr<IDCompositionDevice> dc; ComPtr<IDCompositionTarget> tg; ComPtr<IDCompositionVisual> vi; ComPtr<ID3D11RenderTargetView> rt; Engine& e; UINT W = 0, H = 0;
public:
  HWND hwnd; bool shown = false; explicit Overlay(Engine& en) : e(en) {
    WNDCLASSW c{}; c.lpfnWndProc = ovProc; c.hInstance = GetModuleHandleW(nullptr); c.lpszClassName = L"FrameBoostOverlay"; RegisterClassW(&c);
    hwnd = CreateWindowExW(WS_EX_NOREDIRECTIONBITMAP | WS_EX_TOPMOST | WS_EX_TRANSPARENT | WS_EX_LAYERED | WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW, c.lpszClassName, L"FrameBoost", WS_POPUP, 0, 0, 64, 64, nullptr, nullptr, c.hInstance, nullptr);
    if (!hwnd) fail("Création de la fenêtre d'affichage impossible"); SetLayeredWindowAttributes(hwnd, 0, 255, LWA_ALPHA);
  }
  ~Overlay() { DestroyWindow(hwnd); }
  void size(UINT w, UINT h) {
    if (w == W && h == H) return; W = w; H = h; rt.Reset(); e.ctx->ClearState();
    if (sc) check(sc->ResizeBuffers(0, w, h, DXGI_FORMAT_UNKNOWN, 0), "Redimensionnement"); else {
      ComPtr<IDXGIDevice1> d; check(e.dev.As(&d), "IDXGIDevice1"); d->SetMaximumFrameLatency(3) /* Present ne bloque jamais ; avec l'intervalle 0, Windows garde la plus recente */; d->SetGPUThreadPriority(7); ComPtr<IDXGIAdapter> a; d->GetAdapter(&a); ComPtr<IDXGIFactory2> f; check(a->GetParent(IID_PPV_ARGS(&f)), "IDXGIFactory2");
      DXGI_SWAP_CHAIN_DESC1 s{}; s.Width = w; s.Height = h; s.Format = DXGI_FORMAT_B8G8R8A8_UNORM; s.SampleDesc.Count = 1; s.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT; s.BufferCount = 4; s.Scaling = DXGI_SCALING_STRETCH; s.SwapEffect = DXGI_SWAP_EFFECT_FLIP_DISCARD; s.AlphaMode = DXGI_ALPHA_MODE_IGNORE;
      check(f->CreateSwapChainForComposition(e.dev.Get(), &s, nullptr, &sc), "Création de l'affichage");
      check(DCompositionCreateDevice(d.Get(), __uuidof(IDCompositionDevice), (void**)dc.GetAddressOf()), "DirectComposition"); check(dc->CreateTargetForHwnd(hwnd, TRUE, &tg), "DirectComposition"); check(dc->CreateVisual(&vi), "DirectComposition"); vi->SetContent(sc.Get()); tg->SetRoot(vi.Get()); check(dc->Commit(), "DirectComposition");
    }
  }
  void present(float t) {
    ComPtr<ID3D11Texture2D> b; rt.Reset(); check(sc->GetBuffer(0, IID_PPV_ARGS(&b)), "Tampon"); check(e.dev->CreateRenderTargetView(b.Get(), nullptr, &rt), "Tampon"); e.render(rt.Get(), t); HRESULT hr = sc->Present(0, 0);
    if (hr == DXGI_ERROR_DEVICE_REMOVED || hr == DXGI_ERROR_DEVICE_RESET) fail("La carte graphique a redémarré (pilote). Relance la génération d'images.");
  }
  void show(bool s) { if (s != shown) { shown = s; if (s) SetWindowPos(hwnd, HWND_TOPMOST, 0, 0, 0, 0, SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW); else ShowWindow(hwnd, SW_HIDE); } }
};
/** Petit compteur « 58 > 174 FPS » dessine par Windows (GDI) puis envoye a la carte. */
class Counter {
  HDC dc = CreateCompatibleDC(nullptr); HBITMAP bm; uint32_t* bits = nullptr; HFONT f; Tex tex; Engine& e;
public:
  static const int W = 260, H = 34;
  explicit Counter(Engine& en) : e(en) { BITMAPINFO bi{}; bi.bmiHeader.biSize = sizeof bi.bmiHeader; bi.bmiHeader.biWidth = W; bi.bmiHeader.biHeight = -H; bi.bmiHeader.biPlanes = 1; bi.bmiHeader.biBitCount = 32; bm = CreateDIBSection(dc, &bi, DIB_RGB_COLORS, (void**)&bits, nullptr, 0); SelectObject(dc, bm); f = CreateFontW(24, 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET, 0, 0, ANTIALIASED_QUALITY, 0, L"Segoe UI"); SelectObject(dc, f); SetBkColor(dc, 0); SetTextColor(dc, RGB(255, 255, 255)); tex = e.make(W, H, DXGI_FORMAT_B8G8R8A8_UNORM, D3D11_BIND_SHADER_RESOURCE); }
  ~Counter() { DeleteDC(dc); DeleteObject(bm); DeleteObject(f); }
  void text(const std::wstring& s) { RECT r{ 0, 0, W, H }; FillRect(dc, &r, (HBRUSH)GetStockObject(BLACK_BRUSH)); r.left = 8; DrawTextW(dc, s.c_str(), -1, &r, DT_SINGLELINE | DT_VCENTER); GdiFlush(); e.ctx->UpdateSubresource(tex.t.Get(), 0, nullptr, bits, W * 4, 0); e.setOsd(tex.srv.Get(), 12.0f / e.width(), 12.0f / e.height(), (12.0f + W) / e.width(), (12.0f + H) / e.height()); }
};

static bool raiseGpuPriority() { // passe devant le jeu quand la carte est a 100 % : sinon les images generees arrivent en retard
  SetPriorityClass(GetCurrentProcess(), HIGH_PRIORITY_CLASS); SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_HIGHEST);
  if (auto f = (LONG(WINAPI*)(HANDLE, INT))(void*)GetProcAddress(LoadLibraryW(L"gdi32.dll"), "D3DKMTSetProcessSchedulingPriorityClass")) return f(GetCurrentProcess(), 4 /* HIGH */) >= 0;
  return false;
}
static double refreshOf(HWND w) { MONITORINFOEXW mi{}; mi.cbSize = sizeof mi; DEVMODEW dm{}; dm.dmSize = sizeof dm; if (GetMonitorInfoW(MonitorFromWindow(w, MONITOR_DEFAULTTONEAREST), &mi) && EnumDisplaySettingsW(mi.szDevice, ENUM_CURRENT_SETTINGS, &dm) && dm.dmDisplayFrequency > 1) return dm.dmDisplayFrequency; return 60; }

static int live(Opt o) {
  if (o.foreground) { o.hwnd = GetForegroundWindow(); if (o.hwnd) o.hwnd = rootOf(o.hwnd); } if (!o.hwnd || !IsWindow(o.hwnd)) fail("Fenêtre introuvable : relance le jeu puis actualise la liste.");
  if (IsIconic(o.hwnd)) fail("La fenêtre est réduite : affiche-la d'abord.");
  RoInitialize(RO_INIT_MULTITHREADED); bool prio = raiseGpuPriority(); timeBeginPeriod(1);
  std::string note; GpuInfo g = pickGpu(o.gpu, o.hwnd, note); Engine e; e.init(g.adapter.Get(), o.warp); Overlay ov(e); Counter cnt(e); wgc::Capture cap; cap.start(e.dev.Get(), o.hwnd);
  Pacer pc; pc.mode = o.mode == "low" ? Mode::Low : o.mode == "max" ? Mode::Max : Mode::Mix; pc.mult = o.mult; pc.refreshHz = refreshOf(o.hwnd);
  char b[1024]; snprintf(b, sizeof b, "{\"type\":\"started\",\"hwnd\":%llu,\"gpu\":%s,\"vendor\":\"%s\",\"title\":%s,\"exe\":%s,\"hz\":%.0f,\"prio\":%d,\"note\":%s}", (unsigned long long)(uintptr_t)o.hwnd, jstr(g.name).c_str(), g.vendor.c_str(), jstr(titleOf(o.hwnd)).c_str(), jstr(exeOf(o.hwnd)).c_str(), pc.refreshHz, prio, jstr(note).c_str()); emit(b);
  HANDLE timer = CreateWaitableTimerExW(nullptr, nullptr, 2 /* haute resolution */, TIMER_ALL_ACCESS); if (!timer) timer = CreateWaitableTimerW(nullptr, FALSE, nullptr);
  std::vector<Slot> slots; size_t si = 0; double t0 = nowMs(), statT = t0, posT = 0; int frames = 0, shown = 0, gen = 0, late = 0, have = 0; std::vector<double> delays; double stamp = 0; RECT box{}; bool active = false; UINT W = 0, H = 0;
  auto place = [&]() -> bool { // suit la fenetre du jeu ; faux si rien a afficher
    if (!IsWindow(o.hwnd)) { emit("{\"type\":\"ended\",\"reason\":\"closed\"}"); g_quit = true; return false; }
    HWND fg = GetForegroundWindow(); bool on = !IsIconic(o.hwnd) && IsWindowVisible(o.hwnd) && (o.always || (fg && (fg == o.hwnd || rootOf(fg) == rootOf(o.hwnd))));
    if (on) { RECT r; GetClientRect(o.hwnd, &r); POINT p{ 0, 0 }; ClientToScreen(o.hwnd, &p); OffsetRect(&r, p.x, p.y);
      if (r.right - r.left < 64 || r.bottom - r.top < 64) on = false; else if (!EqualRect(&r, &box)) { box = r; W = r.right - r.left; H = r.bottom - r.top; SetWindowPos(ov.hwnd, HWND_TOPMOST, r.left, r.top, W, H, SWP_NOACTIVATE); if (W != e.width() || H != e.height()) { ov.size(W, H); e.resize(W, H, qual(o.quality)); cnt.text(L"..."); have = 0; } pc.refreshHz = refreshOf(o.hwnd); } }
    if (on != active) { active = on; have = 0; e.forget(); slots.clear(); si = 0; pc.reset(); if (!on) ov.show(false); snprintf(b, sizeof b, "{\"type\":\"%s\"}", on ? "active" : "paused"); emit(b); }
    return on;
  };
  while (!g_quit) {
    double now = nowMs(); if (o.duration > 0 && now - t0 > o.duration * 1000) break;
    if (now - posT > 60) { posT = now; place(); if (g_quit) break; }
    double due = si < slots.size() ? slots[si].due : now + 50; double wait = std::clamp(due - now, 0.0, cap.polling ? 1.0 : 50.0);
    HANDLE hs[] = { g_quitEv, cap.event, timer }; LARGE_INTEGER li; li.QuadPart = -(LONGLONG)std::max(1.0, wait * 10000); SetWaitableTimer(timer, &li, 0, nullptr, nullptr, FALSE);
    if (wait > 0.05) MsgWaitForMultipleObjectsEx(3, hs, 60, QS_ALLINPUT, MWMO_INPUTAVAILABLE); MSG m; while (PeekMessageW(&m, nullptr, 0, 0, PM_REMOVE)) { TranslateMessage(&m); DispatchMessageW(&m); }
    ComPtr<ID3D11Texture2D> tx; ComPtr<wgc::IFrame> fr; double st = 0; int got = 0; double arrived = cap.arrivedMs(); if (!arrived) arrived = nowMs(); // st = heure d'affichage prevue par Windows (souvent future) : sert a la cadence, pas a mesurer le delai
    if (cap.latest(tx, fr, st, got)) {
      if (active && e.width()) {
        D3D11_TEXTURE2D_DESC d; tx->GetDesc(&d); RECT ext{}; POINT p{ 0, 0 }; ClientToScreen(o.hwnd, &p); if (FAILED(DwmGetWindowAttribute(o.hwnd, DWMWA_EXTENDED_FRAME_BOUNDS, &ext, sizeof ext))) GetWindowRect(o.hwnd, &ext);
        // L'image captee peut avoir une autre echelle que l'ecran (jeu qui ignore la mise a l'echelle de Windows) : on convertit en pixels de l'image.
        double kx = (double)d.Width / std::max<LONG>(1, ext.right - ext.left), ky = (double)d.Height / std::max<LONG>(1, ext.bottom - ext.top); if (std::abs(kx - 1) < 0.02) kx = 1; if (std::abs(ky - 1) < 0.02) ky = 1;
        float cw = (float)std::min<double>(d.Width, W * kx), ch = (float)std::min<double>(d.Height, H * ky), cx = (float)std::clamp<double>((p.x - ext.left) * kx, 0, d.Width - cw), cy = (float)std::clamp<double>((p.y - ext.top) * ky, 0, d.Height - ch);
        e.capture(tx.Get(), d.Width, d.Height, cx, cy, cw, ch); wgc::Capture::release(fr);
        if (!(o.dedupe && have && e.incomingIsDuplicate())) {
          bool behind = e.pending() > 1; // carte saturee : on affiche la vraie image et on renonce aux images ajoutees
          e.push(); have++; frames++; stamp = arrived; auto s = pc.onFrame(st, nowMs()); if (behind) late += (int)s.size() - 1; slots = have < 2 || behind ? std::vector<Slot>{ { nowMs(), 1.0f } } : s; si = 0; bool flow = false;
          if (slots[0].t == 1.0f && slots[0].due <= nowMs()) { ov.present(1.0f); ov.show(true); shown++; delays.push_back(nowMs() - stamp); si = 1; } // vraie image d'abord : le calcul ne la retarde pas
          for (size_t i = si; i < slots.size(); i++) flow |= slots[i].t != 1.0f; if (flow) { e.computeFlow(); e.fence(); }
        }
      } else wgc::Capture::release(fr);
    }
    now = nowMs(); if (active && si < slots.size() && now >= slots[si].due - 0.15) {
      while (si + 1 < slots.size() && now >= slots[si + 1].due) si++; // en retard : on saute, on n'empile jamais
      float t = slots[si].t; if (t != 1.0f && e.pending() > 1) late++; else { ov.present(t); e.fence(); ov.show(true); shown++; if (t == 1.0f) delays.push_back(nowMs() - stamp); else gen++; } si++;
    }
    if (now - statT >= 1000) {
      double s = (now - statT) / 1000; statT = now; e.flowTimer.poll(e.ctx.Get()); e.genTimer.poll(e.ctx.Get()); double dl = -1; if (!delays.empty()) { std::nth_element(delays.begin(), delays.begin() + delays.size() / 2, delays.end()); dl = delays[delays.size() / 2]; } delays.clear();
      if (active) { snprintf(b, sizeof b, "{\"type\":\"stats\",\"base\":%.1f,\"out\":%.1f,\"gen\":%.1f,\"mult\":%d,\"delayMs\":%.1f,\"flowMs\":%.2f,\"genMs\":%.2f,\"late\":%.1f,\"hz\":%.0f,\"w\":%u,\"h\":%u}", frames / s, shown / s, gen / s, pc.effective, dl, e.flowTimer.ms(), e.genTimer.ms(), late / s, pc.refreshHz, W, H); emit(b);
        if (o.osd) { wchar_t w[64]; swprintf(w, 64, L"%.0f \u2192 %.0f FPS", frames / s, shown / s); cnt.text(w); } else e.setOsd(nullptr, 0, 0, 0, 0); }
      frames = shown = gen = late = 0;
    }
  }
  ov.show(false); cap.stop(); emit("{\"type\":\"stopped\"}"); return 0;
}

static int pacingTest() { // regles de cadence : attente exacte de chaque mode, plafond de l'ecran, espacement regulier
  bool ok = true; auto exp = [&](bool c, const char* n) { if (!c) { ok = false; emit(std::string("{\"type\":\"pacing\",\"echec\":") + jstr(n) + "}"); } };
  for (int m = 2; m <= 6; m++) for (Mode md : { Mode::Low, Mode::Mix, Mode::Max }) { Pacer p; p.mode = md; p.mult = m; p.refreshHz = 480; std::vector<Slot> s; for (int i = 0; i < 12; i++) s = p.onFrame(i * 33.333, i * 33.333 + 2); double now = 11 * 33.333 + 2;
    exp((int)s.size() == m, "nombre d'images"); int real = -1, nb = 0; for (size_t i = 0; i < s.size(); i++) { if (s[i].t == 1.0f) { real = (int)i; nb++; } exp(std::abs(s[i].due - (now + i * 33.333 / m)) < 0.01, "espacement regulier"); if (i) exp(std::abs(s[i].t - s[i - 1].t - 1.0f / m) < 0.001, "mouvement regulier"); }
    exp(nb == 1, "une seule vraie image"); exp(real == (md == Mode::Low ? 0 : md == Mode::Max ? m - 1 : m / 2), "attente de la vraie image"); }
  { Pacer p; p.mode = Mode::Low; p.refreshHz = 144; double t = 0; std::vector<Slot> s; for (int i = 0; i < 20; i++) { t += i % 2 ? 13.9 : 20.8; s = p.onFrame(t, t); exp(i < 12 || std::abs(s.back().t - 1.5f) < 0.001, "pas de tremblement avec les heures arrondies"); } }
  { Pacer p; p.mult = 6; p.refreshHz = 144; for (int i = 0; i < 12; i++) p.onFrame(i * 16.667, i * 16.667); exp(p.effective == 2, "plafond 144 Hz a 60 FPS"); }
  { Pacer p; p.mult = 4; p.refreshHz = 60; for (int i = 0; i < 12; i++) p.onFrame(i * 16.667, i * 16.667); exp(p.effective == 1, "ecran 60 Hz deja atteint"); exp(p.onFrame(5000, 5000).size() == 1, "reprise apres pause"); }
  emit(std::string("{\"type\":\"pacing-end\",\"ok\":") + (ok ? "true}" : "false}")); return ok ? 0 : 1;
}

int gui(); int autoconf(const std::string& gpu); extern bool g_warp;
int main() {
  SetConsoleOutputCP(CP_UTF8); SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2); g_quitEv = CreateEventW(nullptr, TRUE, FALSE, nullptr);
  int n; LPWSTR* wv = CommandLineToArgvW(GetCommandLineW(), &n); std::vector<std::string> a; for (int i = 1; i < n; i++) a.push_back(utf8(wv[i]));
  std::map<std::string, std::string> kv; for (size_t i = 0; i < a.size(); i++) if (a[i].rfind("--", 0) == 0) kv[a[i].substr(2)] = i + 1 < a.size() && a[i + 1].rfind("--", 0) != 0 ? a[i + 1] : "";
  auto get = [&](const char* k, const char* d) { auto i = kv.find(k); return i == kv.end() || i->second.empty() ? std::string(d) : i->second; }; auto num = [&](const char* k, double d) { return std::atof(get(k, std::to_string(d).c_str()).c_str()); };
  try {
    if (kv.count("list")) { std::vector<HWND> v; EnumWindows(enumWin, (LPARAM)&v); std::string s = "["; for (HWND w : v) { RECT r; GetClientRect(w, &r); s += (s.size() > 1 ? "," : "") + std::string("{\"hwnd\":") + std::to_string((uintptr_t)w) + ",\"title\":" + jstr(titleOf(w)) + ",\"exe\":" + jstr(exeOf(w)) + ",\"w\":" + std::to_string(r.right) + ",\"h\":" + std::to_string(r.bottom) + "}"; } emit(s + "]"); return 0; }
    if (kv.count("gpus")) { std::string s = "["; for (auto& g : listGpus()) if (!g.software) s += (s.size() > 1 ? "," : "") + std::string("{\"name\":") + jstr(g.name) + ",\"vendor\":\"" + g.vendor + "\",\"vramMB\":" + std::to_string(g.vram >> 20) + "}"; emit(s + "]"); return 0; }
    if (kv.count("pacingtest")) return pacingTest();
    if (kv.count("selftest")) return selftest(kv.count("warp"), qual(get("quality", "balanced")), get("dump", ""));
    if (kv.count("batch")) return batch(get("batch", ""), qual(get("quality", "balanced")), kv.count("warp"));
    if (kv.count("demo")) return demo(std::clamp((int)num("demo", 30), 5, 120), num("duration", 0), (int)num("width", 1280), (int)num("height", 720));
    if (kv.count("autoconf")) return autoconf(get("gpu", "auto"));
    if (kv.count("gui") || !kv.count("mult")) return gui();
    Opt o; o.hwnd = (HWND)(uintptr_t)std::strtoull(get("hwnd", "0").c_str(), nullptr, 10); o.foreground = kv.count("foreground"); o.mult = std::clamp((int)num("mult", 2), 2, 6); o.mode = get("mode", "mix"); o.gpu = get("gpu", "auto"); o.quality = get("quality", "balanced"); o.osd = get("osd", "1") == "1"; o.dedupe = get("dedupe", "0") == "1"; o.always = kv.count("always"); o.warp = kv.count("warp"); o.duration = num("duration", 0);
    if (kv.count("parent")) CreateThread(nullptr, 0, stdinThread, nullptr, 0, nullptr);
    return live(o);
  } catch (const Fail& f) { emit("{\"type\":\"error\",\"message\":" + jstr(f.msg) + "}"); return 2; }
}
