// NVIDIA Bridge — sonde. Deux roles, aucun effet sur le systeme :
//   --caps      : capacites reelles des cartes graphiques (DXGI / Direct3D 12), en JSON.
//   --ngx-test  : se comporte comme un jeu DLSS. Appelle l'interface NGX fournie par le moteur place a cote de l'exe
//                 (dxgi.dll), lui fait agrandir une scene connue, puis compare l'image obtenue a la verite.
// Une ligne JSON par etape : si le processus plante, la derniere etape atteinte est connue.
#include <windows.h>
#include <d3d11.h>
#include <d3d12.h>
#include <dxgi1_6.h>
#include <wrl/client.h>
#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>
using Microsoft::WRL::ComPtr;

// ---------- Sortie ----------
static std::string esc(const std::string& s) { std::string o; for (unsigned char c : s) { if (c == '"' || c == '\\') { o += '\\'; o += (char)c; } else if (c < 32) o += ' '; else o += (char)c; } return o; }
static std::string utf8(const wchar_t* w) { int n = WideCharToMultiByte(CP_UTF8, 0, w, -1, nullptr, 0, nullptr, nullptr); std::string s(n > 0 ? n - 1 : 0, 0); if (n > 1) WideCharToMultiByte(CP_UTF8, 0, w, -1, &s[0], n, nullptr, nullptr); return s; }
static std::string fmt(const char* f, ...) { char b[4096]; va_list a; va_start(a, f); vsnprintf(b, sizeof b, f, a); va_end(a); return b; }
static void stage(const char* name, bool ok, const std::string& extra = "") { printf("{\"stage\":\"%s\",\"ok\":%s%s%s}\n", name, ok ? "true" : "false", extra.empty() ? "" : ",", extra.c_str()); fflush(stdout); }
static int fail(const char* name, const std::string& msg) { stage(name, false, "\"error\":\"" + esc(msg) + "\""); return 2; }
static std::string hex(HRESULT h) { return fmt("0x%08X", (unsigned)h); }

// ---------- Capacites ----------
template <class T> static bool feat(ID3D12Device* d, D3D12_FEATURE f, T& v) { return SUCCEEDED(d->CheckFeatureSupport(f, &v, sizeof v)); }

static std::string capsJson(IDXGIAdapter1* a, UINT index) {
  DXGI_ADAPTER_DESC1 d{}; a->GetDesc1(&d);
  std::string drv; LARGE_INTEGER v{};
  if (SUCCEEDED(a->CheckInterfaceSupport(__uuidof(IDXGIDevice), &v))) drv = fmt("%u.%u.%u.%u", HIWORD(v.HighPart), LOWORD(v.HighPart), HIWORD(v.LowPart), LOWORD(v.LowPart));
  std::string j = fmt("\"index\":%u,\"name\":\"%s\",\"vendorId\":%u,\"deviceId\":%u,\"revision\":%u,\"luid\":\"0x%08X_0x%08X\",\"dedicatedBytes\":%llu,\"sharedBytes\":%llu,\"software\":%s,\"driver\":\"%s\"",
    index, esc(utf8(d.Description)).c_str(), d.VendorId, d.DeviceId, d.Revision, (unsigned)d.AdapterLuid.HighPart, (unsigned)d.AdapterLuid.LowPart,
    (unsigned long long)d.DedicatedVideoMemory, (unsigned long long)d.SharedSystemMemory, (d.Flags & DXGI_ADAPTER_FLAG_SOFTWARE) ? "true" : "false", drv.c_str());
  ComPtr<ID3D11Device> d11; D3D_FEATURE_LEVEL fl11{};
  D3D_FEATURE_LEVEL want[] = { D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0 };
  bool ok11 = SUCCEEDED(D3D11CreateDevice(a, D3D_DRIVER_TYPE_UNKNOWN, nullptr, 0, want, 2, D3D11_SDK_VERSION, &d11, &fl11, nullptr));
  j += fmt(",\"d3d11\":%s", ok11 ? "true" : "false");
  ComPtr<ID3D12Device> dev;
  if (FAILED(D3D12CreateDevice(a, D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&dev)))) return j + ",\"d3d12\":false";
  D3D_FEATURE_LEVEL lv[] = { (D3D_FEATURE_LEVEL)0xC200, D3D_FEATURE_LEVEL_12_1, D3D_FEATURE_LEVEL_12_0, D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0 };
  D3D12_FEATURE_DATA_FEATURE_LEVELS fl{ 5, lv, D3D_FEATURE_LEVEL_11_0 }; feat(dev.Get(), D3D12_FEATURE_FEATURE_LEVELS, fl);
  D3D12_FEATURE_DATA_SHADER_MODEL sm{}; for (int m = 0x69; m >= 0x60; m--) { sm.HighestShaderModel = (D3D_SHADER_MODEL)m; if (feat(dev.Get(), D3D12_FEATURE_SHADER_MODEL, sm)) break; sm.HighestShaderModel = (D3D_SHADER_MODEL)0x51; }
  D3D12_FEATURE_DATA_D3D12_OPTIONS1 o1{}; feat(dev.Get(), D3D12_FEATURE_D3D12_OPTIONS1, o1);
  D3D12_FEATURE_DATA_D3D12_OPTIONS4 o4{}; feat(dev.Get(), D3D12_FEATURE_D3D12_OPTIONS4, o4);
  D3D12_FEATURE_DATA_D3D12_OPTIONS5 o5{}; feat(dev.Get(), D3D12_FEATURE_D3D12_OPTIONS5, o5);
  D3D12_FEATURE_DATA_ARCHITECTURE ar{}; feat(dev.Get(), D3D12_FEATURE_ARCHITECTURE, ar);
  j += fmt(",\"d3d12\":true,\"featureLevel\":\"%d.%d\",\"shaderModel\":\"%d.%d\",\"waveOps\":%s,\"waveMin\":%u,\"waveMax\":%u,\"native16bit\":%s,\"raytracingTier\":\"%d.%d\",\"uma\":%s",
    (int)fl.MaxSupportedFeatureLevel >> 12, ((int)fl.MaxSupportedFeatureLevel >> 8) & 15, (int)sm.HighestShaderModel >> 4, (int)sm.HighestShaderModel & 15,
    o1.WaveOps ? "true" : "false", o1.WaveLaneCountMin, o1.WaveLaneCountMax, o4.Native16BitShaderOpsSupported ? "true" : "false", (int)o5.RaytracingTier / 10, (int)o5.RaytracingTier % 10, ar.UMA ? "true" : "false");
  return j;
}
static int caps() {
  ComPtr<IDXGIFactory1> f; HRESULT hr = CreateDXGIFactory1(IID_PPV_ARGS(&f)); if (FAILED(hr)) return fail("caps", "DXGI " + hex(hr));
  ComPtr<IDXGIAdapter1> a; for (UINT i = 0; f->EnumAdapters1(i, a.ReleaseAndGetAddressOf()) == S_OK; i++) stage("adapter", true, capsJson(a.Get(), i));
  stage("done", true); return 0;
}

// ---------- Interface NGX (disposition binaire publique, compilee par MSVC) ----------
// MSVC range les surcharges d'une meme methode en ordre inverse de declaration : d'ou l'ordre ci-dessous, avec un nom par emplacement.
struct NgxParams {
  virtual void setPtr(const char*, void*) = 0; virtual void setRes12(const char*, ID3D12Resource*) = 0; virtual void setRes11(const char*, void*) = 0; virtual void setI(const char*, int) = 0;
  virtual void setUI(const char*, unsigned) = 0; virtual void setD(const char*, double) = 0; virtual void setF(const char*, float) = 0; virtual void setULL(const char*, unsigned long long) = 0;
  virtual unsigned getPtr(const char*, void**) const = 0; virtual unsigned getRes12(const char*, ID3D12Resource**) const = 0; virtual unsigned getRes11(const char*, void**) const = 0; virtual unsigned getI(const char*, int*) const = 0;
  virtual unsigned getUI(const char*, unsigned*) const = 0; virtual unsigned getD(const char*, double*) const = 0; virtual unsigned getF(const char*, float*) const = 0; virtual unsigned getULL(const char*, unsigned long long*) const = 0;
  virtual void reset() = 0;
};
struct NgxHandle { unsigned id; };
struct NgxPathList { const wchar_t* const* path; unsigned length; };
struct NgxLogging { void* callback; int level; bool disableOther; };
struct NgxCommon { NgxPathList paths; void* internal; NgxLogging log; };
static const unsigned NGX_OK = 1, NGX_SUPERSAMPLING = 1, NGX_SDK = 0x15;
typedef unsigned (*FnInit)(unsigned long long, const wchar_t*, ID3D12Device*, unsigned, const NgxCommon*);
typedef unsigned (*FnCaps)(NgxParams**);
typedef unsigned (*FnCreate)(ID3D12GraphicsCommandList*, unsigned, NgxParams*, NgxHandle**);
typedef unsigned (*FnEval)(ID3D12GraphicsCommandList*, const NgxHandle*, NgxParams*, void*);
typedef unsigned (*FnRelease)(NgxHandle*);
typedef unsigned (*FnShutdown)(ID3D12Device*);

// ---------- Scene de test : motifs fins et bords nets, definis en tout point ----------
struct Rgb { float r, g, b; };
static Rgb scene(float x, float y, float W, float H) { // x, y en pixels de la grande image
  float u = x / W, v = y / H; Rgb c{ 0.25f + 0.35f * u, 0.30f + 0.25f * v, 0.45f - 0.20f * u };
  float dx = x - W * 0.3f, dy = y - H * 0.45f, r = std::sqrt(dx * dx + dy * dy);
  if (r < H * 0.3f) { float s = 0.5f + 0.5f * std::sin(r * r * 0.006f * (720.f / H)); c = { 0.15f + 0.7f * s, 0.15f + 0.6f * s, 0.2f + 0.5f * s }; }
  if (x > W * 0.58f && x < W * 0.92f && y > H * 0.12f && y < H * 0.5f) { bool k = (int(std::floor(x / 7.f)) + int(std::floor(y / 7.f))) & 1; c = k ? Rgb{ 0.85f, 0.8f, 0.7f } : Rgb{ 0.1f, 0.12f, 0.18f }; }
  if (y > H * 0.58f && y < H * 0.9f && x > W * 0.55f) { float l = std::fmod(x + y * 0.35f + 1000.f, 13.f); if (l < 2.2f) c = { 0.9f, 0.45f, 0.2f }; }
  return c;
}
static uint16_t half(float f) { uint32_t x; memcpy(&x, &f, 4); int e = int((x >> 23) & 255) - 112; uint32_t m = (x >> 13) & 1023, s = (x >> 16) & 0x8000; if (e <= 0) return (uint16_t)s; if (e >= 31) return (uint16_t)(s | 0x7BFF); return (uint16_t)(s | (e << 10) | m); }
static float unhalf(uint16_t h) { int e = (h >> 10) & 31, m = h & 1023; float s = (h & 0x8000) ? -1.f : 1.f; if (e == 31) return NAN; return e ? s * std::ldexp(1.f + m / 1024.f, e - 15) : s * std::ldexp(m / 1024.f, -14); }
static float halton(int i, int b) { float f = 1, r = 0; while (i > 0) { f /= b; r += f * (i % b); i /= b; } return r; }

struct Image { int w, h; std::vector<Rgb> p; };
static double psnr(const Image& a, const Image& b) { // bords exclus (8 %)
  double e = 0; long long n = 0; int mx = a.w / 12, my = a.h / 12;
  for (int y = my; y < a.h - my; y++) for (int x = mx; x < a.w - mx; x++) { const Rgb &p = a.p[y * a.w + x], &q = b.p[y * a.w + x]; double r = p.r - q.r, g = p.g - q.g, l = p.b - q.b; e += r * r + g * g + l * l; n += 3; }
  if (std::isnan(e)) return 0; return e <= 0 ? 99 : -10 * std::log10(e / n);
}
static void saveBmp(const std::wstring& path, const Image& im) {
  FILE* f = _wfopen(path.c_str(), L"wb"); if (!f) return; int row = (im.w * 3 + 3) & ~3; BITMAPFILEHEADER fh{}; BITMAPINFOHEADER ih{};
  fh.bfType = 0x4D42; fh.bfOffBits = sizeof fh + sizeof ih; fh.bfSize = fh.bfOffBits + row * im.h; ih.biSize = sizeof ih; ih.biWidth = im.w; ih.biHeight = im.h; ih.biPlanes = 1; ih.biBitCount = 24;
  fwrite(&fh, sizeof fh, 1, f); fwrite(&ih, sizeof ih, 1, f); std::vector<uint8_t> l(row);
  auto q = [](float v) { return (uint8_t)(std::min(1.f, std::max(0.f, v)) * 255 + 0.5f); };
  for (int y = im.h - 1; y >= 0; y--) { for (int x = 0; x < im.w; x++) { const Rgb& c = im.p[y * im.w + x]; l[x * 3] = q(c.b); l[x * 3 + 1] = q(c.g); l[x * 3 + 2] = q(c.r); } fwrite(l.data(), 1, row, f); }
  fclose(f);
}

struct Opt { int adapter = -1; bool warp = false; int outW = 1280, outH = 720, frames = 48; float ratio = 2, pan = 0, sign = -1; std::wstring dump; };

static LONG WINAPI onCrash(EXCEPTION_POINTERS* e);
static int ngxTest(const Opt& o) {
  int W = o.outW, H = o.outH, w = (int)std::lround(W / o.ratio), h = (int)std::lround(H / o.ratio);
  ComPtr<IDXGIFactory4> f; HRESULT hr = CreateDXGIFactory1(IID_PPV_ARGS(&f)); if (FAILED(hr)) return fail("dxgi", hex(hr));
  ComPtr<IDXGIAdapter1> a; if (o.warp) hr = f->EnumWarpAdapter(IID_PPV_ARGS(&a)); else hr = f->EnumAdapters1(std::max(0, o.adapter), &a);
  if (FAILED(hr)) return fail("adapter", "Carte introuvable " + hex(hr));
  DXGI_ADAPTER_DESC1 d{}; a->GetDesc1(&d); // ce que verrait un jeu : peut etre l'identite annoncee par le moteur
  stage("adapter", true, fmt("\"seenName\":\"%s\",\"seenVendorId\":%u", esc(utf8(d.Description)).c_str(), d.VendorId));
  ComPtr<ID3D12Device> dev; if (FAILED(hr = D3D12CreateDevice(a.Get(), D3D_FEATURE_LEVEL_11_0, IID_PPV_ARGS(&dev)))) return fail("device", hex(hr));
  D3D12_COMMAND_QUEUE_DESC qd{}; ComPtr<ID3D12CommandQueue> q; if (FAILED(hr = dev->CreateCommandQueue(&qd, IID_PPV_ARGS(&q)))) return fail("device", hex(hr));
  ComPtr<ID3D12CommandAllocator> al; ComPtr<ID3D12GraphicsCommandList> cl; ComPtr<ID3D12Fence> fence;
  if (FAILED(dev->CreateCommandAllocator(D3D12_COMMAND_LIST_TYPE_DIRECT, IID_PPV_ARGS(&al))) || FAILED(dev->CreateCommandList(0, D3D12_COMMAND_LIST_TYPE_DIRECT, al.Get(), nullptr, IID_PPV_ARGS(&cl))) || FAILED(dev->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&fence)))) return fail("device", "file de commandes");
  HANDLE ev = CreateEventW(nullptr, FALSE, FALSE, nullptr); UINT64 fv = 0;
  auto submit = [&]() -> HRESULT { // execute, attend, rouvre la liste
    HRESULT r = cl->Close(); if (FAILED(r)) return r; ID3D12CommandList* l[] = { cl.Get() }; q->ExecuteCommandLists(1, l); q->Signal(fence.Get(), ++fv); fence->SetEventOnCompletion(fv, ev);
    if (WaitForSingleObject(ev, 60000) != WAIT_OBJECT_0) return HRESULT_FROM_WIN32(WAIT_TIMEOUT);
    if (FAILED(r = dev->GetDeviceRemovedReason())) return r; if (FAILED(r = al->Reset())) return r; return cl->Reset(al.Get(), nullptr); };
  stage("device", true);

  HMODULE ngx = LoadLibraryW(L"nvngx.dll"); if (!ngx) ngx = LoadLibraryW(L"_nvngx.dll");
  if (!ngx) return fail("ngx", "Aucune interface DLSS : le moteur n'est pas actif.");
  wchar_t mod[MAX_PATH]{}; GetModuleFileNameW(ngx, mod, MAX_PATH);
  auto fn = [&](const char* n) { return (void*)GetProcAddress(ngx, n); };
  auto init = (FnInit)fn("NVSDK_NGX_D3D12_Init_Ext"); auto getCaps = (FnCaps)fn("NVSDK_NGX_D3D12_GetCapabilityParameters"); auto create = (FnCreate)fn("NVSDK_NGX_D3D12_CreateFeature");
  auto eval = (FnEval)fn("NVSDK_NGX_D3D12_EvaluateFeature"); auto rel = (FnRelease)fn("NVSDK_NGX_D3D12_ReleaseFeature"); auto shut = (FnShutdown)fn("NVSDK_NGX_D3D12_Shutdown1");
  if (!init || !getCaps || !create || !eval) return fail("ngx", "Interface DLSS incomplete dans " + utf8(mod));
  wchar_t dir[MAX_PATH]{}; GetModuleFileNameW(nullptr, dir, MAX_PATH); *wcsrchr(dir, L'\\') = 0; const wchar_t* pl[] = { dir };
  NgxCommon common{}; common.paths = { pl, 1 };
  SetUnhandledExceptionFilter(onCrash); // le moteur a pu installer le sien
  unsigned r = init(0x4E564252, dir, dev.Get(), NGX_SDK, &common); if (r != NGX_OK) return fail("ngx", "Initialisation refusee " + hex(r));
  NgxParams* P = nullptr; r = getCaps(&P); if (r != NGX_OK || !P) return fail("ngx", "Parametres refuses " + hex(r));
  int avail = 0; P->getI("SuperSampling.Available", &avail);
  stage("ngx", avail != 0, "\"module\":\"" + esc(utf8(mod)) + "\"" + (avail ? "" : ",\"error\":\"DLSS annonce indisponible\"")); if (!avail) return 2;

  // Textures
  auto tex = [&](int tw, int th, DXGI_FORMAT fm, D3D12_RESOURCE_FLAGS fl, D3D12_RESOURCE_STATES st, ComPtr<ID3D12Resource>& out) {
    D3D12_HEAP_PROPERTIES hp{ D3D12_HEAP_TYPE_DEFAULT }; D3D12_RESOURCE_DESC rd{}; rd.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D; rd.Width = tw; rd.Height = th; rd.DepthOrArraySize = 1; rd.MipLevels = 1; rd.Format = fm; rd.SampleDesc.Count = 1; rd.Flags = fl;
    return dev->CreateCommittedResource(&hp, D3D12_HEAP_FLAG_NONE, &rd, st, nullptr, IID_PPV_ARGS(&out)); };
  auto buf = [&](UINT64 size, D3D12_HEAP_TYPE t, D3D12_RESOURCE_STATES st, ComPtr<ID3D12Resource>& out) {
    D3D12_HEAP_PROPERTIES hp{ t }; D3D12_RESOURCE_DESC rd{}; rd.Dimension = D3D12_RESOURCE_DIMENSION_BUFFER; rd.Width = size; rd.Height = 1; rd.DepthOrArraySize = 1; rd.MipLevels = 1; rd.SampleDesc.Count = 1; rd.Layout = D3D12_TEXTURE_LAYOUT_ROW_MAJOR;
    return dev->CreateCommittedResource(&hp, D3D12_HEAP_FLAG_NONE, &rd, st, nullptr, IID_PPV_ARGS(&out)); };
  const auto SRV = D3D12_RESOURCE_STATE_NON_PIXEL_SHADER_RESOURCE; const auto UAV = D3D12_RESOURCE_STATE_UNORDERED_ACCESS;
  const auto CF = DXGI_FORMAT_R16G16B16A16_FLOAT;
  ComPtr<ID3D12Resource> color, depth, mv, out, upC, upD, upM, back, qb;
  UINT pc = (w * 8 + 255) & ~255, pd = (w * 4 + 255) & ~255, pm = (w * 4 + 255) & ~255, po = (W * 8 + 255) & ~255;
  if (FAILED(tex(w, h, CF, D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET, SRV, color)) || FAILED(tex(w, h, DXGI_FORMAT_R32_FLOAT, D3D12_RESOURCE_FLAG_NONE, SRV, depth)) || FAILED(tex(w, h, DXGI_FORMAT_R16G16_FLOAT, D3D12_RESOURCE_FLAG_NONE, SRV, mv)) || FAILED(tex(W, H, CF, D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS, UAV, out)) ||
      FAILED(buf((UINT64)pc * h, D3D12_HEAP_TYPE_UPLOAD, D3D12_RESOURCE_STATE_GENERIC_READ, upC)) || FAILED(buf((UINT64)pd * h, D3D12_HEAP_TYPE_UPLOAD, D3D12_RESOURCE_STATE_GENERIC_READ, upD)) || FAILED(buf((UINT64)pm * h, D3D12_HEAP_TYPE_UPLOAD, D3D12_RESOURCE_STATE_GENERIC_READ, upM)) ||
      FAILED(buf((UINT64)po * H, D3D12_HEAP_TYPE_READBACK, D3D12_RESOURCE_STATE_COPY_DEST, back)) || FAILED(buf(16, D3D12_HEAP_TYPE_READBACK, D3D12_RESOURCE_STATE_COPY_DEST, qb))) return fail("create", "memoire graphique insuffisante");
  D3D12_QUERY_HEAP_DESC qh{ D3D12_QUERY_HEAP_TYPE_TIMESTAMP, 2, 0 }; ComPtr<ID3D12QueryHeap> qheap; dev->CreateQueryHeap(&qh, IID_PPV_ARGS(&qheap)); UINT64 freq = 1; q->GetTimestampFrequency(&freq);

  P->setUI("CreationNodeMask", 1); P->setUI("VisibilityNodeMask", 1); P->setUI("Width", w); P->setUI("Height", h); P->setUI("OutWidth", W); P->setUI("OutHeight", H);
  P->setI("PerfQualityValue", o.ratio >= 2.9f ? 3 : o.ratio >= 1.95f ? 0 : o.ratio >= 1.65f ? 1 : 2); P->setI("DLSS.Feature.Create.Flags", 2 /* vecteurs en basse definition */); P->setI("DLSS.Enable.Output.Subrects", 0);
  NgxHandle* handle = nullptr; r = create(cl.Get(), NGX_SUPERSAMPLING, P, &handle); if (r != NGX_OK || !handle) return fail("create", "Creation DLSS refusee " + hex(r));
  if (FAILED(hr = submit())) return fail("create", "La carte a refuse la creation " + hex(hr));
  stage("create", true, fmt("\"render\":\"%dx%d\",\"output\":\"%dx%d\"", w, h, W, H));

  auto barrier = [&](ID3D12Resource* res, D3D12_RESOURCE_STATES from, D3D12_RESOURCE_STATES to) { D3D12_RESOURCE_BARRIER b{}; b.Type = D3D12_RESOURCE_BARRIER_TYPE_TRANSITION; b.Transition.pResource = res; b.Transition.Subresource = D3D12_RESOURCE_BARRIER_ALL_SUBRESOURCES; b.Transition.StateBefore = from; b.Transition.StateAfter = to; cl->ResourceBarrier(1, &b); };
  auto copyIn = [&](ID3D12Resource* t, ID3D12Resource* u, DXGI_FORMAT fm, UINT pitch) { barrier(t, SRV, D3D12_RESOURCE_STATE_COPY_DEST); D3D12_TEXTURE_COPY_LOCATION dst{}, src{}; dst.pResource = t; dst.Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX; src.pResource = u; src.Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT; src.PlacedFootprint.Footprint = { fm, (UINT)w, (UINT)h, 1, pitch }; cl->CopyTextureRegion(&dst, 0, 0, 0, &src, nullptr); barrier(t, D3D12_RESOURCE_STATE_COPY_DEST, SRV); };
  uint8_t *mc, *md, *mm; D3D12_RANGE none{ 0, 0 }; upC->Map(0, &none, (void**)&mc); upD->Map(0, &none, (void**)&md); upM->Map(0, &none, (void**)&mm);
  for (int y = 0; y < h; y++) { float* z = (float*)(md + (size_t)pd * y); uint16_t* m = (uint16_t*)(mm + (size_t)pm * y); for (int x = 0; x < w; x++) { z[x] = 0.5f; m[x * 2] = half(-o.pan / o.ratio); m[x * 2 + 1] = 0; } }
  copyIn(depth.Get(), upD.Get(), DXGI_FORMAT_R32_FLOAT, pd); copyIn(mv.Get(), upM.Get(), DXGI_FORMAT_R16G16_FLOAT, pm);

  std::vector<double> ms; int phases = std::max(8, (int)std::ceil(8 * o.ratio * o.ratio)); float shift = 0;
  for (int i = 0; i < o.frames; i++) {
    shift = o.pan * i; float jx = halton(i % phases + 1, 2) - 0.5f, jy = halton(i % phases + 1, 3) - 0.5f;
    for (int y = 0; y < h; y++) { uint16_t* p = (uint16_t*)(mc + (size_t)pc * y); for (int x = 0; x < w; x++) { Rgb c = scene((x + 0.5f + o.sign * jx) * o.ratio - shift, (y + 0.5f + o.sign * jy) * o.ratio, W, H); p[x * 4] = half(c.r); p[x * 4 + 1] = half(c.g); p[x * 4 + 2] = half(c.b); p[x * 4 + 3] = half(1); } }
    copyIn(color.Get(), upC.Get(), CF, pc);
    P->setRes12("Color", color.Get()); P->setRes12("Output", out.Get()); P->setRes12("Depth", depth.Get()); P->setRes12("MotionVectors", mv.Get());
    P->setF("Jitter.Offset.X", jx); P->setF("Jitter.Offset.Y", jy); P->setF("MV.Scale.X", 1); P->setF("MV.Scale.Y", 1); P->setF("Sharpness", 0); P->setI("Reset", i == 0);
    P->setUI("DLSS.Render.Subrect.Dimensions.Width", w); P->setUI("DLSS.Render.Subrect.Dimensions.Height", h); P->setF("FrameTimeDeltaInMsec", 16.6f);
    cl->EndQuery(qheap.Get(), D3D12_QUERY_TYPE_TIMESTAMP, 0);
    r = eval(cl.Get(), handle, P, nullptr); if (r != NGX_OK) return fail("evaluate", fmt("Image %d refusee ", i) + hex(r));
    cl->EndQuery(qheap.Get(), D3D12_QUERY_TYPE_TIMESTAMP, 1); cl->ResolveQueryData(qheap.Get(), D3D12_QUERY_TYPE_TIMESTAMP, 0, 2, qb.Get(), 0);
    if (i == o.frames - 1) { barrier(out.Get(), UAV, D3D12_RESOURCE_STATE_COPY_SOURCE); D3D12_TEXTURE_COPY_LOCATION dst{}, src{}; src.pResource = out.Get(); src.Type = D3D12_TEXTURE_COPY_TYPE_SUBRESOURCE_INDEX; dst.pResource = back.Get(); dst.Type = D3D12_TEXTURE_COPY_TYPE_PLACED_FOOTPRINT; dst.PlacedFootprint.Footprint = { CF, (UINT)W, (UINT)H, 1, po }; cl->CopyTextureRegion(&dst, 0, 0, 0, &src, nullptr); }
    if (FAILED(hr = submit())) return fail("evaluate", fmt("La carte s'est arretee a l'image %d ", i) + hex(hr));
    UINT64* ts; D3D12_RANGE rr{ 0, 16 }; if (SUCCEEDED(qb->Map(0, &rr, (void**)&ts))) { if (i >= o.frames / 2 && ts[1] > ts[0]) ms.push_back((ts[1] - ts[0]) * 1000.0 / freq); qb->Unmap(0, &none); }
  }
  double med = 0; if (!ms.empty()) { std::sort(ms.begin(), ms.end()); med = ms[ms.size() / 2]; }
  stage("evaluate", true, fmt("\"frames\":%d,\"gpuMs\":%.3f", o.frames, med));

  // Verdict : l'image rendue doit etre plus proche de la verite qu'un simple etirement.
  Image ref{ W, H, std::vector<Rgb>(W * H) }, bil = ref, got = ref, low{ w, h, std::vector<Rgb>(w * h) };
  for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { Rgb s{ 0, 0, 0 }; for (int k = 0; k < 16; k++) { Rgb c = scene(x + (k % 4 + 0.5f) / 4 - shift, y + (k / 4 + 0.5f) / 4, W, H); s.r += c.r / 16; s.g += c.g / 16; s.b += c.b / 16; } ref.p[y * W + x] = s; }
  for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) low.p[y * w + x] = scene((x + 0.5f) * o.ratio - shift, (y + 0.5f) * o.ratio, W, H);
  for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { float fx = std::min(w - 1.f, std::max(0.f, (x + 0.5f) / o.ratio - 0.5f)), fy = std::min(h - 1.f, std::max(0.f, (y + 0.5f) / o.ratio - 0.5f)); int x0 = (int)fx, y0 = (int)fy, x1 = std::min(w - 1, x0 + 1), y1 = std::min(h - 1, y0 + 1); float ax = fx - x0, ay = fy - y0;
    auto L = [&](float Rgb::*m) { return (low.p[y0 * w + x0].*m * (1 - ax) + low.p[y0 * w + x1].*m * ax) * (1 - ay) + (low.p[y1 * w + x0].*m * (1 - ax) + low.p[y1 * w + x1].*m * ax) * ay; }; bil.p[y * W + x] = { L(&Rgb::r), L(&Rgb::g), L(&Rgb::b) }; }
  uint8_t* mb; D3D12_RANGE all{ 0, (SIZE_T)po * H }; if (FAILED(back->Map(0, &all, (void**)&mb))) return fail("quality", "lecture impossible");
  for (int y = 0; y < H; y++) { const uint16_t* p = (const uint16_t*)(mb + (size_t)po * y); for (int x = 0; x < W; x++) got.p[y * W + x] = { unhalf(p[x * 4]), unhalf(p[x * 4 + 1]), unhalf(p[x * 4 + 2]) }; } back->Unmap(0, &none);
  if (!o.dump.empty()) { CreateDirectoryW(o.dump.c_str(), nullptr); saveBmp(o.dump + L"\\reference.bmp", ref); saveBmp(o.dump + L"\\etirement.bmp", bil); saveBmp(o.dump + L"\\moteur.bmp", got); }
  double pg = psnr(got, ref), pb = psnr(bil, ref); bool good = pg > pb + 0.5;
  stage("quality", good, fmt("\"psnrEngine\":%.2f,\"psnrBilinear\":%.2f", pg, pb) + (good ? "" : ",\"error\":\"L'image n'est pas meilleure qu'un simple etirement\""));
  if (rel) rel(handle); if (shut) shut(dev.Get());
  stage("done", good); return good ? 0 : 3;
}

// Plantage dans le moteur ou le pilote : on dit ou, puis on s'arrete.
static LONG WINAPI onCrash(EXCEPTION_POINTERS* e) {
  void* at = e->ExceptionRecord->ExceptionAddress; HMODULE m = nullptr; wchar_t n[MAX_PATH] = L"?";
  if (GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT, (LPCWSTR)at, &m)) GetModuleFileNameW(m, n, MAX_PATH);
  const wchar_t* b = wcsrchr(n, L'\\'); std::string mod = utf8(b ? b + 1 : n);
  stage("crash", false, fmt("\"error\":\"Plantage %s dans %s\",\"offset\":\"0x%llX\"", hex((HRESULT)e->ExceptionRecord->ExceptionCode).c_str(), esc(mod).c_str(), (unsigned long long)((uintptr_t)at - (uintptr_t)m)));
  TerminateProcess(GetCurrentProcess(), 4); return EXCEPTION_EXECUTE_HANDLER;
}

int wmain(int c, wchar_t** v) {
  SetUnhandledExceptionFilter(onCrash);
  SetErrorMode(SEM_FAILCRITICALERRORS | SEM_NOGPFAULTERRORBOX); // pas de fenetre d'erreur : l'application lit le code de sortie
  Opt o; std::wstring mode;
  for (int i = 1; i < c; i++) { std::wstring a = v[i]; auto num = [&] { return i + 1 < c ? _wtof(v[++i]) : 0.0; };
    if (a == L"--caps" || a == L"--ngx-test") mode = a; else if (a == L"--warp") o.warp = true; else if (a == L"--adapter") o.adapter = (int)num(); else if (a == L"--width") o.outW = (int)num(); else if (a == L"--height") o.outH = (int)num();
    else if (a == L"--ratio") o.ratio = (float)num(); else if (a == L"--frames") o.frames = (int)num(); else if (a == L"--pan") o.pan = (float)num(); else if (a == L"--jitter-sign") o.sign = (float)num(); else if (a == L"--dump" && i + 1 < c) o.dump = v[++i]; }
  if (o.outW < 320 || o.outW > 7680 || o.outH < 180 || o.outH > 4320 || !(o.ratio >= 1 && o.ratio <= 3) || o.frames < 2 || o.frames > 1000) return fail("args", "Parametres hors limites");
  int code = mode == L"--caps" ? caps() : mode == L"--ngx-test" ? ngxTest(o) : fail("args", "Usage : --caps | --ngx-test [--adapter N | --warp] [--width --height --ratio --frames --pan --dump dossier]");
  fflush(stdout); TerminateProcess(GetCurrentProcess(), code); return code; // sortie immediate : le resultat est ecrit, inutile de dependre du dechargement du moteur
}
