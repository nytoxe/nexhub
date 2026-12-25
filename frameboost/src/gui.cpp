// Interface FrameBoost : une seule fenetre, sans installation. Lance le moteur (ce meme programme) dans un processus a part.
#include "common.h"
#include <shlobj.h>
#include <objidl.h>
#include <algorithm>
namespace Gdiplus { using std::min; using std::max; }
#include <gdiplus.h>
#include <array>
#include <functional>
#include <map>
using namespace Gdiplus;
bool capturable(HWND w); std::string titleOf(HWND w); std::string exeOf(HWND w);
namespace {
const UINT WM_LINE = WM_APP + 1, WM_ENDED = WM_APP + 2; const wchar_t* CLS = L"FrameBoostUI";
std::wstring wide(const std::string& s) { int n = MultiByteToWideChar(CP_UTF8, 0, s.c_str(), (int)s.size(), nullptr, 0); std::wstring w(n, 0); MultiByteToWideChar(CP_UTF8, 0, s.c_str(), (int)s.size(), w.data(), n); return w; }
// Lecture d'un champ dans une ligne JSON simple du moteur (jamais imbriquee).
std::string jget(const std::string& j, const char* k) {
  std::string key = std::string("\"") + k + "\":"; size_t p = j.find(key); if (p == std::string::npos) return ""; p += key.size(); std::string o;
  if (j[p] == '"') { for (p++; p < j.size() && j[p] != '"'; p++) { if (j[p] == '\\' && p + 1 < j.size()) p++; o += j[p]; } } else while (p < j.size() && j[p] != ',' && j[p] != '}') o += j[p++]; return o;
}
double jnum(const std::string& j, const char* k) { return std::atof(jget(j, k).c_str()); }

std::map<std::string, std::string> cfg = { { "gpu", "auto" }, { "mult", "2" }, { "mode", "mix" }, { "quality", "balanced" }, { "osd", "1" }, { "dedupe", "0" }, { "done", "" } }; std::map<std::string, std::string> pcInfo;
const std::map<std::string, std::vector<std::string>> VALID = { { "gpu", { "auto", "amd", "nvidia", "intel" } }, { "mult", { "2", "3", "4", "5", "6" } }, { "mode", { "low", "mix", "max" } }, { "quality", { "tiny", "perf", "balanced", "high" } }, { "osd", { "0", "1" } }, { "dedupe", { "0", "1" } }, { "done", { "", "1" } } };
std::wstring dir() { static std::wstring d = [] { wchar_t* p = nullptr; std::wstring r; if (SUCCEEDED(SHGetKnownFolderPath(FOLDERID_LocalAppData, 0, nullptr, &p))) r = p; CoTaskMemFree(p); r += L"\\FrameBoost"; CreateDirectoryW(r.c_str(), nullptr); return r; }(); return d; }
void saveCfg() { if (FILE* f = _wfopen((dir() + L"\\reglages.ini").c_str(), L"wb")) { for (auto& [k, v] : cfg) fprintf(f, "%s=%s\n", k.c_str(), v.c_str()); for (auto& [k, v] : pcInfo) fprintf(f, "pc.%s=%s\n", k.c_str(), v.c_str()); fclose(f); } }
void loadCfg() { if (FILE* f = _wfopen((dir() + L"\\reglages.ini").c_str(), L"rb")) { char b[512]; while (fgets(b, sizeof b, f)) { std::string l = b; while (!l.empty() && (l.back() == '\n' || l.back() == '\r')) l.pop_back(); size_t e = l.find('='); if (e == std::string::npos) continue; std::string k = l.substr(0, e), v = l.substr(e + 1);
  if (k.rfind("pc.", 0) == 0) pcInfo[k.substr(3)] = v; else { auto it = VALID.find(k); if (it != VALID.end() && std::find(it->second.begin(), it->second.end(), v) != it->second.end()) cfg[k] = v; } } fclose(f); } }
std::deque<std::string> journal; void note(const std::string& s) { journal.push_back(s); if (journal.size() > 400) journal.pop_front(); }

HWND hw; float K = 1; bool hotkeyOk = false, admin = false; std::string status = "Prêt", error, info; std::string stats, game, gpuName; bool prio = false;
struct Proc { HANDLE h = nullptr, in = nullptr; int id = 0; std::string kind; } eng; int nextId = 1; std::function<void()> after;
struct Reader { HANDLE out; int id; HANDLE proc; };
DWORD WINAPI readThread(LPVOID p) {
  auto* r = (Reader*)p; std::string buf; char c[2048]; DWORD n; while (ReadFile(r->out, c, sizeof c, &n, nullptr) && n) { buf.append(c, n); size_t e; while ((e = buf.find('\n')) != std::string::npos) { auto* l = new std::string(buf.substr(0, e)); buf.erase(0, e + 1); if (!PostMessageW(hw, WM_LINE, r->id, (LPARAM)l)) delete l; } }
  WaitForSingleObject(r->proc, 5000); DWORD code = 0; GetExitCodeProcess(r->proc, &code); PostMessageW(hw, WM_ENDED, r->id, code); CloseHandle(r->out); CloseHandle(r->proc); delete r; return 0;
}
bool spawn(const std::string& kind, const std::wstring& args) {
  wchar_t exe[MAX_PATH]; GetModuleFileNameW(nullptr, exe, MAX_PATH); std::wstring cmd = L"\"" + std::wstring(exe) + L"\" " + args; SECURITY_ATTRIBUTES sa{ sizeof sa, nullptr, TRUE }; HANDLE ir, iw, or_, ow; if (!CreatePipe(&ir, &iw, &sa, 0)) return false; if (!CreatePipe(&or_, &ow, &sa, 0)) { CloseHandle(ir); CloseHandle(iw); return false; }
  SetHandleInformation(iw, HANDLE_FLAG_INHERIT, 0); SetHandleInformation(or_, HANDLE_FLAG_INHERIT, 0); STARTUPINFOW si{}; si.cb = sizeof si; si.dwFlags = STARTF_USESTDHANDLES; si.hStdInput = ir; si.hStdOutput = ow; si.hStdError = ow; PROCESS_INFORMATION pi{};
  BOOL ok = CreateProcessW(exe, cmd.data(), nullptr, nullptr, TRUE, CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi); CloseHandle(ir); CloseHandle(ow); if (!ok) { CloseHandle(iw); CloseHandle(or_); error = "Impossible de démarrer le moteur (antivirus ?)."; return false; }
  CloseHandle(pi.hThread); eng.in = iw; eng.h = pi.hProcess; eng.id = nextId++; eng.kind = kind; note("> " + utf8(args)); HANDLE t = CreateThread(nullptr, 0, readThread, new Reader{ or_, eng.id, pi.hProcess }, 0, nullptr); if (t) CloseHandle(t); return true;
}
bool running() { return eng.id != 0; }
void stopEngine() { if (running() && eng.in) { DWORD n; WriteFile(eng.in, "q", 1, &n, nullptr); CloseHandle(eng.in); eng.in = nullptr; } }
void redraw() { InvalidateRect(hw, nullptr, FALSE); }
void autoconf();
void start(HWND target) {
  if (running()) { if (eng.kind == "live") { after = [=] { start(target); }; stopEngine(); } return; }
  error.clear(); info.clear(); stats.clear(); game.clear(); std::wstring a = target ? L"--hwnd " + std::to_wstring((uintptr_t)target) : L"--foreground";
  a += L" --parent"; for (const char* k : { "mult", "mode", "gpu", "quality", "osd", "dedupe" }) a += L" --" + wide(k) + L" " + wide(cfg[k]); if (spawn("live", a)) status = "Démarrage…"; redraw();
}
HWND liveTarget = nullptr;
void toggle() { if (running()) { after = nullptr; if (eng.kind == "live") stopEngine(); return; } HWND f = GetForegroundWindow(); f = f ? GetAncestor(f, GA_ROOTOWNER) : f; if (!f || f == hw) { error = "Va d'abord dans ton jeu, puis appuie sur Ctrl + Alt + G."; redraw(); return; } start(f); }
void autoconf() { if (running()) { if (eng.kind == "live") { after = autoconf; stopEngine(); } return; } error.clear(); info.clear(); if (spawn("auto", L"--autoconf --gpu " + wide(cfg["gpu"]))) status = "Analyse de ton PC, quelques secondes…"; redraw(); }
void setCfg(const char* k, const std::string& v) { if (cfg[k] == v) return; cfg[k] = v; saveCfg(); if (eng.kind == "live" && running() && liveTarget) start(liveTarget); redraw(); }

void onLine(const std::string& l) {
  std::string t = jget(l, "type"); if (t != "stats" || journal.empty() || jget(journal.back(), "type") != "stats") note(l); else journal.back() = l;
  if (t == "started") { game = jget(l, "title"); gpuName = jget(l, "gpu"); info = jget(l, "note"); prio = jnum(l, "prio") != 0; liveTarget = (HWND)(uintptr_t)std::strtoull(jget(l, "hwnd").c_str(), nullptr, 10); }
  else if (t == "active") status = "Actif"; else if (t == "paused") { status = "En pause : reviens dans le jeu"; stats.clear(); } else if (t == "stats") { status = "Actif"; stats = l; } else if (t == "error") error = jget(l, "message"); else if (t == "ended") info = "Le jeu a été fermé.";
  else if (t == "autoconf") { for (const char* k : { "quality", "mult", "mode" }) cfg[k] = jget(l, k); for (const char* k : { "gpu", "vendor", "w", "h", "hz", "maxHz", "load" }) pcInfo[k] = jget(l, k); cfg["done"] = "1"; info = jget(l, "note"); if (info.empty()) info = "Réglages choisis pour ton PC."; saveCfg(); }
  redraw();
}
void onEnd(int id, DWORD code) {
  if (id != eng.id) return; if (eng.in) CloseHandle(eng.in); if (code && error.empty()) error = "Le moteur s'est arrêté (code " + std::to_string(code) + "). Clique sur « Copier le diagnostic »."; eng = Proc{}; status = "Prêt"; stats.clear(); note("fin " + std::to_string(code)); auto f = after; after = nullptr; if (f) f(); redraw();
}
void copyDiag() {
  std::string s = "FrameBoost 1.0\r\nadmin=" + std::to_string(admin) + "\r\n"; for (auto& [k, v] : cfg) s += k + "=" + v + " "; s += "\r\n"; for (auto& [k, v] : pcInfo) s += k + "=" + v + " "; s += "\r\n"; for (auto& j : journal) if (jget(j, "title").empty()) s += j + "\r\n"; else s += "started " + jget(j, "gpu") + " hz=" + jget(j, "hz") + " prio=" + jget(j, "prio") + "\r\n"; // le titre de la fenetre reste prive
  std::wstring w = wide(s); if (OpenClipboard(hw)) { EmptyClipboard(); if (HGLOBAL g = GlobalAlloc(GMEM_MOVEABLE, (w.size() + 1) * 2)) { memcpy(GlobalLock(g), w.c_str(), (w.size() + 1) * 2); GlobalUnlock(g); SetClipboardData(CF_UNICODETEXT, g); } CloseClipboard(); info = "Diagnostic copié : colle-le dans la conversation."; } redraw();
}
void pickWindow() {
  std::vector<HWND> v; EnumWindows([](HWND w, LPARAM p) -> BOOL { DWORD pid; GetWindowThreadProcessId(w, &pid); if (pid != GetCurrentProcessId() && capturable(w)) ((std::vector<HWND>*)p)->push_back(w); return TRUE; }, (LPARAM)&v);
  HMENU m = CreatePopupMenu(); if (v.empty()) AppendMenuW(m, MF_GRAYED, 0, L"Aucune fenêtre : lance d'abord ton jeu"); for (size_t i = 0; i < v.size() && i < 40; i++) { std::wstring t = wide(titleOf(v[i]).substr(0, 70)), e; for (wchar_t c : t) { e += c; if (c == L'&') e += c; } AppendMenuW(m, 0, i + 1, e.c_str()); }
  POINT p; GetCursorPos(&p); int r = TrackPopupMenu(m, TPM_RETURNCMD, p.x, p.y, 0, hw, nullptr); DestroyMenu(m); if (r > 0) { start(v[r - 1]); SetForegroundWindow(v[r - 1]); }
}
void demoWindow() { wchar_t exe[MAX_PATH]; GetModuleFileNameW(nullptr, exe, MAX_PATH); ShellExecuteW(hw, nullptr, exe, L"--demo 30", nullptr, SW_SHOWNORMAL); }

// ---------- Dessin ----------
struct Hit { RectF r; std::function<void()> f; std::string id; }; std::vector<Hit> hits; int hot = -1, focusIx = -1; bool keyNav = false;
const Color BG(255, 13, 16, 24), CARD(255, 22, 27, 39), LINE(255, 44, 53, 74), TX(255, 236, 240, 247), DIM(255, 150, 161, 184), AC(255, 45, 225, 194), INK(255, 8, 28, 26), WARN(255, 255, 190, 92);
void round(GraphicsPath& p, RectF r, float d) { d = std::min(d, std::min(r.Width, r.Height)); p.AddArc(r.X, r.Y, d, d, 180, 90); p.AddArc(r.GetRight() - d, r.Y, d, d, 270, 90); p.AddArc(r.GetRight() - d, r.GetBottom() - d, d, d, 0, 90); p.AddArc(r.X, r.GetBottom() - d, d, d, 90, 90); p.CloseFigure(); }
void box(Graphics& g, RectF r, Color fill, Color edge, float rad = 16) { GraphicsPath p; round(p, r, rad); SolidBrush b(fill); g.FillPath(&b, &p); Pen e(edge, 1); g.DrawPath(&e, &p); }
void text(Graphics& g, const std::string& s, RectF r, float size, Color c, bool bold = false, int align = 0, bool wrap = false) { static FontFamily fam(L"Segoe UI"); const FontFamily* ff = fam.IsAvailable() ? &fam : FontFamily::GenericSansSerif(); Font f(ff, size, bold ? FontStyleBold : FontStyleRegular, UnitPixel); StringFormat sf; sf.SetAlignment((StringAlignment)align); sf.SetLineAlignment(wrap ? StringAlignmentNear : StringAlignmentCenter); if (!wrap) sf.SetFormatFlags(StringFormatFlagsNoWrap); sf.SetTrimming(StringTrimmingEllipsisCharacter); SolidBrush b(c); std::wstring w = wide(s); g.DrawString(w.c_str(), -1, &f, r, &sf, &b); }
bool button(Graphics& g, RectF r, const std::string& id, const std::string& label, const std::string& sub, bool on, std::function<void()> f, bool primary = false) {
  int ix = (int)hits.size(); bool h = hot == ix, k = keyNav && focusIx == ix; hits.push_back({ r, f, id }); Color fill = primary ? AC : on ? Color(255, 20, 62, 66) : h ? Color(255, 38, 46, 65) : Color(255, 29, 35, 50); box(g, r, fill, on || k ? AC : LINE, 14); if (k) { GraphicsPath p; round(p, RectF(r.X - 2, r.Y - 2, r.Width + 4, r.Height + 4), 16); Pen e(TX, 1.5f); g.DrawPath(&e, &p); }
  if (sub.empty()) text(g, label, r, 14, primary ? INK : TX, true, 1); else { text(g, label, RectF(r.X, r.Y + 7, r.Width, 20), 14, TX, true, 1); text(g, sub, RectF(r.X + 4, r.Y + 27, r.Width - 8, 18), 11.5f, on ? Color(255, 170, 222, 216) : DIM, false, 1); } return h;
}
const float WW = 560, HH = 712;
void paint(Graphics& g) {
  hits.clear(); g.SetSmoothingMode(SmoothingModeAntiAlias); g.SetTextRenderingHint(TextRenderingHintAntiAliasGridFit); g.Clear(BG); g.ScaleTransform(K, K); const float X = 24, W = WW - 48; float y = 18;
  text(g, "FRAMEBOOST", RectF(X, y, 260, 30), 22, TX, true); bool act = !stats.empty(); text(g, status, RectF(X + 180, y, W - 180, 30), 13, act ? AC : DIM, true, 2); y += 42;
  // Etat : FPS en grand, ou marche a suivre
  box(g, RectF(X, y, W, 132), CARD, LINE);
  if (act) {
    char b[160]; snprintf(b, sizeof b, "%.0f  →  %.0f", jnum(stats, "base"), jnum(stats, "out")); text(g, b, RectF(X + 18, y + 10, 300, 48), 38, AC, true); text(g, "images par seconde", RectF(X + 18, y + 56, 260, 20), 12.5f, DIM);
    snprintf(b, sizeof b, "Attente ajoutée : %.1f ms", std::max(0.0, jnum(stats, "delayMs"))); text(g, b, RectF(X + 18, y + 80, 260, 20), 13, TX); double cost = jnum(stats, "flowMs") + jnum(stats, "genMs") * (jnum(stats, "mult") - 1); if (cost > 0) { snprintf(b, sizeof b, "Calcul : %.1f ms par image du jeu", cost); text(g, b, RectF(X + 18, y + 100, 280, 20), 13, TX); }
    text(g, game, RectF(X + 300, y + 16, W - 318, 20), 13, TX, true, 2); text(g, gpuName, RectF(X + 280, y + 38, W - 298, 20), 12, DIM, false, 2); text(g, prio ? "Priorité carte : haute" : "Priorité carte : normale", RectF(X + 280, y + 58, W - 298, 20), 12, DIM, false, 2);
    int real = (int)jnum(stats, "mult"); snprintf(b, sizeof b, "x%d réel (écran %.0f Hz)", real, jnum(stats, "hz")); text(g, b, RectF(X + 280, y + 100, W - 298, 20), 12, real < std::atoi(cfg["mult"].c_str()) ? WARN : DIM, false, 2);
  } else {
    text(g, "1. Mets ton jeu en « Fenêtré sans bordure »", RectF(X + 18, y + 14, W - 36, 24), 14.5f, TX, true); text(g, hotkeyOk ? "2. Dans le jeu, appuie sur Ctrl + Alt + G" : "2. Clique sur « Choisir la fenêtre du jeu »", RectF(X + 18, y + 42, W - 36, 24), 14.5f, TX, true); text(g, hotkeyOk ? "Même raccourci pour arrêter." : "Le raccourci Ctrl + Alt + G est déjà pris par une autre application.", RectF(X + 18, y + 66, W - 36, 20), 12.5f, DIM);
    std::string p = pcInfo["gpu"].empty() ? "PC pas encore analysé" : pcInfo["gpu"] + "  ·  " + pcInfo["w"] + "×" + pcInfo["h"] + "  ·  " + pcInfo["hz"] + " Hz"; text(g, p, RectF(X + 18, y + 98, W - 36, 20), 12.5f, AC, true);
  } y += 142;
  std::string msg = !error.empty() ? error : act && jnum(stats, "late") > std::max(2.0, jnum(stats, "gen") * 0.1) ? "Ta carte est saturée : limite les FPS du jeu ou choisis « Rapide »." : std::atoi(pcInfo["maxHz"].c_str()) > std::atoi(pcInfo["hz"].c_str()) + 5 ? "Ton écran peut monter à " + pcInfo["maxHz"] + " Hz : active-le dans les paramètres d'affichage de Windows." : info;
  text(g, msg, RectF(X, y - 4, W, 36), 12.5f, !error.empty() || msg != info ? WARN : DIM, false, 0, true); y += 32;
  auto row = [&](const char* title, const char* key, std::vector<std::array<std::string, 3>> it) { text(g, title, RectF(X, y, W, 20), 13, DIM, true); y += 24; float gap = 8, w = (W - gap * (it.size() - 1)) / it.size(), h = it[0][2].empty() ? 40 : 52; for (size_t i = 0; i < it.size(); i++) { std::string v = it[i][0], k = key; button(g, RectF(X + i * (w + gap), y, w, h), k + v, it[i][1], it[i][2], cfg[key] == v, [=] { setCfg(k.c_str(), v); }); } y += h + 14; };
  row("Ma carte graphique", "gpu", { { "amd", "AMD", "" }, { "nvidia", "NVIDIA", "" }, { "intel", "Intel", "" }, { "auto", "Auto", "" } });
  row("Multiplicateur", "mult", { { "2", "x2", "" }, { "3", "x3", "" }, { "4", "x4", "" }, { "5", "x5", "" }, { "6", "x6", "" } });
  row("Priorité", "mode", { { "low", "Latence mini", "vraie image immédiate" }, { "mix", "Équilibré", "conseillé" }, { "max", "Image max", "le plus propre" } });
  row("Précision du calcul", "quality", { { "tiny", "Mini", "" }, { "perf", "Rapide", "" }, { "balanced", "Normale", "" }, { "high", "Haute", "" } });
  float hw2 = (W - 8) / 2; button(g, RectF(X, y, hw2, 34), "osd", cfg["osd"] == "1" ? "Compteur de FPS : oui" : "Compteur de FPS : non", "", cfg["osd"] == "1", [] { setCfg("osd", cfg["osd"] == "1" ? "0" : "1"); }); button(g, RectF(X + hw2 + 8, y, hw2, 34), "dedupe", cfg["dedupe"] == "1" ? "Vidéo / Remote Play : oui" : "Vidéo / Remote Play : non", "", cfg["dedupe"] == "1", [] { setCfg("dedupe", cfg["dedupe"] == "1" ? "0" : "1"); }); y += 48;
  if (eng.kind == "live") button(g, RectF(X, y, W, 44), "stop", "Arrêter", "", false, [] { after = nullptr; stopEngine(); }, true); else button(g, RectF(X, y, W, 44), "pick", "Choisir la fenêtre du jeu", "", false, pickWindow, true); y += 52;
  float w3 = (W - 16) / 3; button(g, RectF(X, y, w3, 34), "auto", "Réglage auto", "", false, autoconf); button(g, RectF(X + w3 + 8, y, w3, 34), "demo", "Démo", "", false, demoWindow); button(g, RectF(X + 2 * (w3 + 8), y, w3, 34), "diag", "Copier le diagnostic", "", false, copyDiag);
}
int hitAt(LPARAM l) { float x = (short)LOWORD(l) / K, y = (short)HIWORD(l) / K; for (size_t i = 0; i < hits.size(); i++) if (hits[i].r.Contains(x, y)) return (int)i; return -1; }
void place(UINT dpi, const RECT* at) { K = dpi / 96.0f; RECT wa; SystemParametersInfoW(SPI_GETWORKAREA, 0, &wa, 0); float fit = (wa.bottom - wa.top - 40) / HH; K = std::min(K, fit); RECT r{ 0, 0, (LONG)(WW * K), (LONG)(HH * K) }; DWORD st = WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX; AdjustWindowRectEx(&r, st, FALSE, 0); int w = r.right - r.left, h = r.bottom - r.top; SetWindowPos(hw, nullptr, at ? at->left : (wa.right + wa.left - w) / 2, at ? at->top : std::max<int>(wa.top, (wa.bottom + wa.top - h) / 2), w, h, SWP_NOZORDER); }
LRESULT CALLBACK proc(HWND w, UINT m, WPARAM a, LPARAM l) {
  switch (m) {
    case WM_LINE: { auto* s = (std::string*)l; if ((int)a == eng.id) onLine(*s); delete s; return 0; }
    case WM_ENDED: onEnd((int)a, (DWORD)l); return 0;
    case WM_HOTKEY: toggle(); return 0;
    case WM_ERASEBKGND: return 1;
    case WM_DPICHANGED: place(HIWORD(a), (RECT*)l); redraw(); return 0;
    case WM_MOUSEMOVE: { int h = hitAt(l); keyNav = false; if (h != hot) { hot = h; redraw(); } TRACKMOUSEEVENT t{ sizeof t, TME_LEAVE, w, 0 }; TrackMouseEvent(&t); return 0; }
    case WM_MOUSELEAVE: hot = -1; redraw(); return 0;
    case WM_SETCURSOR: if (LOWORD(l) == HTCLIENT) { SetCursor(LoadCursorW(nullptr, hot >= 0 ? IDC_HAND : IDC_ARROW)); return TRUE; } break;
    case WM_LBUTTONUP: { int h = hitAt(l); if (h >= 0) { auto f = hits[h].f; f(); redraw(); } return 0; }
    case WM_KEYDOWN: if (hits.empty()) return 0; if (a == VK_TAB || a == VK_RIGHT || a == VK_DOWN) { focusIx = (focusIx + (a == VK_TAB && GetKeyState(VK_SHIFT) < 0 ? (int)hits.size() - 1 : 1)) % (int)hits.size(); keyNav = true; redraw(); } else if (a == VK_LEFT || a == VK_UP) { focusIx = (std::max(focusIx, 0) + (int)hits.size() - 1) % (int)hits.size(); keyNav = true; redraw(); } else if ((a == VK_SPACE || a == VK_RETURN) && keyNav && focusIx >= 0 && focusIx < (int)hits.size()) { auto f = hits[focusIx].f; f(); redraw(); } return 0;
    case WM_PAINT: { PAINTSTRUCT ps; HDC dc = BeginPaint(w, &ps); RECT r; GetClientRect(w, &r); { Bitmap bm(r.right, r.bottom, PixelFormat32bppRGB); Graphics g(&bm); paint(g); Graphics s(dc); s.DrawImage(&bm, 0, 0, r.right, r.bottom); } EndPaint(w, &ps); return 0; }
    case WM_DESTROY: after = nullptr; stopEngine(); PostQuitMessage(0); return 0;
  }
  return DefWindowProcW(w, m, a, l);
}
bool isAdmin() { BOOL r = FALSE; SID_IDENTIFIER_AUTHORITY n = SECURITY_NT_AUTHORITY; PSID s; if (AllocateAndInitializeSid(&n, 2, SECURITY_BUILTIN_DOMAIN_RID, DOMAIN_ALIAS_RID_ADMINS, 0, 0, 0, 0, 0, 0, &s)) { CheckTokenMembership(nullptr, s, &r); FreeSid(s); } return r; }
}
int gui() {
  std::wstring cl = GetCommandLineW(); admin = isAdmin();
  if (!admin && cl.find(L"--gui") == std::wstring::npos) { // droits administrateur : la carte peut traiter nos images avant celles du jeu, donc moins de delai. Refus = on continue normalement.
    wchar_t exe[MAX_PATH]; GetModuleFileNameW(nullptr, exe, MAX_PATH); SHELLEXECUTEINFOW s{}; s.cbSize = sizeof s; s.lpVerb = L"runas"; s.lpFile = exe; s.lpParameters = L"--gui"; s.nShow = SW_SHOWNORMAL; if (ShellExecuteExW(&s)) return 0;
  }
  HANDLE one = CreateMutexW(nullptr, TRUE, L"FrameBoostUniqueInstance"); if (one && GetLastError() == ERROR_ALREADY_EXISTS) { if (HWND o = FindWindowW(CLS, nullptr)) { ShowWindow(o, SW_RESTORE); SetForegroundWindow(o); } return 0; }
  ULONG_PTR tk; GdiplusStartupInput gi; GdiplusStartup(&tk, &gi, nullptr); loadCfg(); HINSTANCE hi = GetModuleHandleW(nullptr);
  WNDCLASSW c{}; c.lpfnWndProc = proc; c.hInstance = hi; c.lpszClassName = CLS; c.hIcon = LoadIconW(hi, MAKEINTRESOURCEW(1)); RegisterClassW(&c);
  hw = CreateWindowExW(0, CLS, L"FrameBoost", WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX, CW_USEDEFAULT, CW_USEDEFAULT, 600, 800, nullptr, nullptr, hi, nullptr); BOOL dark = TRUE; HMODULE dw = LoadLibraryW(L"dwmapi.dll"); if (auto f = (HRESULT(WINAPI*)(HWND, DWORD, LPCVOID, DWORD))(void*)GetProcAddress(dw, "DwmSetWindowAttribute")) f(hw, 20, &dark, sizeof dark);
  hotkeyOk = RegisterHotKey(hw, 1, MOD_CONTROL | MOD_ALT | MOD_NOREPEAT, 'G'); place(GetDpiForWindow(hw), nullptr); ShowWindow(hw, SW_SHOW); if (cfg["done"].empty()) autoconf();
  MSG m; while (GetMessageW(&m, nullptr, 0, 0) > 0) { TranslateMessage(&m); DispatchMessageW(&m); } return 0;
}
