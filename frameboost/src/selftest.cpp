// Test de qualite sans jeu ni ecran : compare les images generees a la vraie image (calculee) et aux solutions naives.
#include "engine.h"
struct V3 { float r, g, b; };
static float hashf(int x, int y) { uint32_t h = x * 374761393u + y * 668265263u; h = (h ^ (h >> 13)) * 1274126177u; return ((h ^ (h >> 16)) & 0xFFFF) / 65535.0f; }
static float noise(float x, float y) { int xi = (int)std::floor(x), yi = (int)std::floor(y); float u = x - xi, v = y - yi; u = u * u * (3 - 2 * u); v = v * v * (3 - 2 * v);
  return (hashf(xi, yi) * (1 - u) + hashf(xi + 1, yi) * u) * (1 - v) + (hashf(xi, yi + 1) * (1 - u) + hashf(xi + 1, yi + 1) * u) * v; }
struct Motion { const char* name; float cx, cy, ox, oy; }; // deplacement camera et objet, px / image
static V3 scene(float x, float y, float t, const Motion& m, int W, int H) {
  if (x > 40 && x < 260 && y > 30 && y < 60) { bool on = (((int)x / 6) * 7 + ((int)y / 6) * 3) % 5 < 2; return on ? V3{ 1, 1, 1 } : V3{ .05f, .05f, .08f }; } // interface fixe
  float ox = W * 0.5f + m.ox * t, oy = H * 0.55f + m.oy * t, dx = (x - ox) / 70, dy = (y - oy) / 110; if (dx * dx + dy * dy < 1) { float n = noise((x - ox) / 9 + 500, (y - oy) / 9 + 500); return { .8f * n + .2f, .3f * n, .15f }; }
  float u = x + m.cx * t, v = y + m.cy * t, n = .5f * noise(u / 60, v / 60) + .3f * noise(u / 17, v / 17) + .2f * noise(u / 5, v / 5); return { n * .7f, n * .85f, n };
}
static std::vector<uint8_t> draw(float t, const Motion& m, int W, int H) {
  std::vector<uint8_t> o(W * H * 4); for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { V3 c = scene(x + .5f, y + .5f, t, m, W, H); uint8_t* p = &o[(y * W + x) * 4]; p[0] = (uint8_t)(c.b * 255 + .5f); p[1] = (uint8_t)(c.g * 255 + .5f); p[2] = (uint8_t)(c.r * 255 + .5f); p[3] = 255; } return o;
}
static double psnr(const std::vector<uint8_t>& a, const std::vector<uint8_t>& b, int W, int x0, int y0, int x1, int y1) {
  double s = 0; for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) for (int c = 0; c < 3; c++) { double d = (double)a[(y * W + x) * 4 + c] - b[(y * W + x) * 4 + c]; s += d * d; } s /= 3.0 * (x1 - x0) * (y1 - y0); return s < 1e-6 ? 99 : 10 * std::log10(65025 / s);
}
static std::vector<uint8_t> readback(Engine& e, ID3D11Texture2D* t, int W, int H) {
  D3D11_TEXTURE2D_DESC d; t->GetDesc(&d); d.Usage = D3D11_USAGE_STAGING; d.BindFlags = 0; d.CPUAccessFlags = D3D11_CPU_ACCESS_READ; ComPtr<ID3D11Texture2D> r; check(e.dev->CreateTexture2D(&d, nullptr, &r), "lecture"); e.ctx->CopyResource(r.Get(), t);
  D3D11_MAPPED_SUBRESOURCE m; check(e.ctx->Map(r.Get(), 0, D3D11_MAP_READ, 0, &m), "lecture"); std::vector<uint8_t> o(W * H * 4); for (int y = 0; y < H; y++) memcpy(&o[y * W * 4], (uint8_t*)m.pData + y * m.RowPitch, W * 4); e.ctx->Unmap(r.Get(), 0); return o;
}
static void bmp(const std::string& path, const std::vector<uint8_t>& p, int W, int H) {
  BITMAPFILEHEADER f{}; BITMAPINFOHEADER i{}; i.biSize = sizeof i; i.biWidth = W; i.biHeight = -H; i.biPlanes = 1; i.biBitCount = 32; f.bfType = 0x4D42; f.bfOffBits = sizeof f + sizeof i; f.bfSize = f.bfOffBits + (DWORD)p.size();
  if (FILE* o = fopen(path.c_str(), "wb")) { fwrite(&f, sizeof f, 1, o); fwrite(&i, sizeof i, 1, o); fwrite(p.data(), 1, p.size(), o); fclose(o); }
}
int selftest(bool warp, Quality q, const std::string& dump) {
  const int W = 1280, H = 720; Engine e; e.init(nullptr, warp); e.resize(W, H, q); Tex out = e.make(W, H, DXGI_FORMAT_B8G8R8A8_UNORM, D3D11_BIND_RENDER_TARGET); bool ok = true;
  auto load = [&](const std::vector<uint8_t>& p) { e.ctx->UpdateSubresource(e.incoming(), 0, nullptr, p.data(), W * 4, 0); };
  const Motion ms[] = { { "camera", 14, 3, 14 * -1.0f, -3 }, { "objet", 0, 0, 22, 9 }, { "camera+objet", 18, 0, 12, 6 }, { "rapide", 60, 10, 0, 0 }, { "immobile", 0, 0, 0, 0 } };
  for (auto& m : ms) {
    auto A = draw(0, m, W, H), B = draw(1, m, W, H); load(A); e.push(); load(B); bool dup = e.incomingIsDuplicate(), still = !m.cx && !m.cy && !m.ox && !m.oy; e.push(); e.computeFlow();
    if (dup != still) { ok = false; emit("{\"type\":\"selftest\",\"error\":\"detection de double incorrecte\"}"); }
    for (float t : { 1.5f, 0.25f, 1.25f, 0.5f }) {
      auto gt = draw(t, m, W, H); e.render(out.rtv.Get(), t); auto g = readback(e, out.t.Get(), W, H); double full = psnr(g, gt, W, 0, 0, W, H), dupP = psnr(B, gt, W, 0, 0, W, H), hud = psnr(g, gt, W, 44, 34, 256, 56);
      std::vector<uint8_t> bl(B.size()); for (size_t i = 0; i < bl.size(); i++) bl[i] = (A[i] + B[i]) / 2; double mix = psnr(bl, gt, W, 0, 0, W, H);
      bool pass = still ? full > 45 : full > std::max(dupP, mix) + 3 && hud > 22; ok &= pass; char b[320];
      snprintf(b, sizeof b, "{\"type\":\"selftest\",\"scene\":\"%s\",\"t\":%.2f,\"psnr\":%.1f,\"repetition\":%.1f,\"melange\":%.1f,\"interface\":%.1f,\"ok\":%s}", m.name, t, full, dupP, mix, hud, pass ? "true" : "false"); emit(b);
      if (!dump.empty()) { char n[64]; snprintf(n, sizeof n, "\\%s_%.2f", m.name, t); bmp(dump + n + "_gen.bmp", g, W, H); bmp(dump + n + "_vrai.bmp", gt, W, H); }
    }
  }
  emit(std::string("{\"type\":\"selftest-end\",\"ok\":") + (ok ? "true}" : "false}")); return ok ? 0 : 1;
}
static std::vector<uint8_t> readBmp(const std::string& path, int& W, int& H) {
  FILE* f = fopen(path.c_str(), "rb"); if (!f) fail("Image introuvable : " + path); BITMAPFILEHEADER a; BITMAPINFOHEADER b; if (fread(&a, sizeof a, 1, f) != 1 || fread(&b, sizeof b, 1, f) != 1 || b.biBitCount != 32) { fclose(f); fail("BMP 32 bits attendu"); }
  W = b.biWidth; H = std::abs(b.biHeight); std::vector<uint8_t> o(W * H * 4); fseek(f, a.bfOffBits, SEEK_SET); for (int y = 0; y < H; y++) if (fread(&o[(b.biHeight < 0 ? y : H - 1 - y) * W * 4], 1, W * 4, f) != (size_t)W * 4) break; fclose(f); return o;
}
/** Genere des images a partir de fichiers. Liste : une ligne « Z A B t sortie » (Z = image precedant A, ou -). */
int batch(const std::string& list, Quality q, bool warp) {
  Engine e; e.init(nullptr, warp); Tex out; FILE* f = fopen(list.c_str(), "r"); if (!f) fail("Liste introuvable"); char z[260], a[260], b[260], o[260]; float t; std::string last; int W = 0, H = 0;
  while (fscanf(f, "%259s %259s %259s %f %259s", z, a, b, &t, o) == 5) {
    if (last != std::string(a) + b) { int w, h; auto A = readBmp(a, w, h); auto B = readBmp(b, w, h); if (w != W || h != H) { W = w; H = h; e.resize(W, H, q); out = e.make(W, H, DXGI_FORMAT_B8G8R8A8_UNORM, D3D11_BIND_RENDER_TARGET); }
      auto put = [&](const std::vector<uint8_t>& p) { e.ctx->UpdateSubresource(e.incoming(), 0, nullptr, p.data(), W * 4, 0); e.push(); }; if (z[0] != '-') { put(readBmp(z, w, h)); put(A); e.computeFlow(); } else put(A); put(B); e.computeFlow(); last = std::string(a) + b; }
    e.render(out.rtv.Get(), t); bmp(o, readback(e, out.t.Get(), W, H), W, H);
  }
  fclose(f); return 0;
}
