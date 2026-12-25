// Reglage automatique : mesure la vraie vitesse de la carte a la vraie definition de l'ecran, puis choisit.
#include "engine.h"
struct Cost { double flow, gen; };
static Cost measure(Engine& e, UINT W, UINT H, Quality q, double ms) {
  e.resize(W, H, q); Tex out = e.make(W, H, DXGI_FORMAT_B8G8R8A8_UNORM, D3D11_BIND_RENDER_TARGET); std::vector<uint32_t> a(W * H), b(W * H); // texture bruitee, decalee de 6 px
  auto px = [](int x, int y) { uint32_t h = (x / 6) * 374761393u + (y / 6) * 668265263u; h = (h ^ (h >> 13)) * 1274126177u; return h & 0xFFFFFF; };
  for (UINT y = 0; y < H; y++) for (UINT x = 0; x < W; x++) { a[y * W + x] = px(x, y); b[y * W + x] = px(x + 6, y); }
  e.flowTimer.init(e.dev.Get()); e.genTimer.init(e.dev.Get()); double end = nowMs() + ms; int n = 0;
  for (auto* p : { &a, &b }) { e.ctx->UpdateSubresource(e.incoming(), 0, nullptr, p->data(), W * 4, 0); e.push(); }
  while (nowMs() < end || n < 3) { e.push(); e.computeFlow(); e.render(out.rtv.Get(), 0.5f); e.fence(); n++; while (e.pending() > 2) Sleep(0); e.flowTimer.poll(e.ctx.Get()); e.genTimer.poll(e.ctx.Get()); }
  while (e.pending()) Sleep(0); e.flowTimer.poll(e.ctx.Get()); e.genTimer.poll(e.ctx.Get()); return { e.flowTimer.ms(), e.genTimer.ms() };
}
/** Regle : le calcul ne doit pas manger plus de 10 % (ideal) de la carte, sinon le jeu perd des images et le delai monte. */
int autoconf(const std::string& gpu) {
  POINT o{ 0, 0 }; HMONITOR m = MonitorFromPoint(o, MONITOR_DEFAULTTOPRIMARY); MONITORINFOEXW mi{}; mi.cbSize = sizeof mi; GetMonitorInfoW(m, &mi); UINT W = mi.rcMonitor.right - mi.rcMonitor.left, H = mi.rcMonitor.bottom - mi.rcMonitor.top;
  DEVMODEW dm{}; dm.dmSize = sizeof dm; double hz = EnumDisplaySettingsW(mi.szDevice, ENUM_CURRENT_SETTINGS, &dm) && dm.dmDisplayFrequency > 1 ? dm.dmDisplayFrequency : 60; double best = hz;
  DEVMODEW x{}; x.dmSize = sizeof x; for (DWORD i = 0; EnumDisplaySettingsW(mi.szDevice, i, &x); i++) if (x.dmPelsWidth == W && x.dmPelsHeight == H) best = std::max<double>(best, x.dmDisplayFrequency);
  std::string note; GpuInfo g = pickGpu(gpu, GetDesktopWindow(), note); Engine e; e.init(g.adapter.Get());
  int mult = std::clamp((int)std::ceil(hz / 60 - 0.2), 2, 4); auto load = [&](Cost c) { return 60 * (c.flow + (mult - 1) * c.gen) / 10; }; // % de carte a 60 images/s
  Cost c = measure(e, W, H, Quality::Balanced, 900); std::string q = "balanced"; double l = load(c); if (l <= 0) { q = "perf"; } // chronometre GPU indisponible : prudence
  if (l > 10) { c = measure(e, W, H, Quality::Perf, 700); q = "perf"; l = load(c); } if (l > 14) { c = measure(e, W, H, Quality::Tiny, 700); q = "tiny"; l = load(c); } while (l > 25 && mult > 2) { mult--; l = load(c); }
  char b[1200]; snprintf(b, sizeof b, "{\"type\":\"autoconf\",\"gpu\":%s,\"vendor\":\"%s\",\"w\":%u,\"h\":%u,\"hz\":%.0f,\"maxHz\":%.0f,\"quality\":\"%s\",\"mult\":%d,\"mode\":\"mix\",\"flowMs\":%.2f,\"genMs\":%.2f,\"load\":%.1f,\"note\":%s}", jstr(g.name).c_str(), g.vendor.c_str(), W, H, hz, best, q.c_str(), mult, c.flow, c.gen, l, jstr(note).c_str()); emit(b); return 0;
}
