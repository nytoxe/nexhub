#include "engine.h"
// Shaders precompiles (voir build.sh) : demarrage immediat, aucune compilation chez l'utilisateur.
#define EMBED(n) asm(".section .rdata,\"dr\"\n.balign 16\n.globl cso_" #n "\ncso_" #n ":\n.incbin \"cso/" #n ".cso\"\n.globl cso_" #n "_end\ncso_" #n "_end:\n.byte 0\n.text\n"); extern "C" const char cso_##n[], cso_##n##_end[];
EMBED(CSDown) EMBED(CSFlow) EMBED(CSProp) EMBED(CSGlobal) EMBED(CSOcc) EMBED(CSSplat) EMBED(CSRefine) EMBED(CSClean) EMBED(CSDiff) EMBED(VSFull) EMBED(PSFinal) EMBED(PSCrop)

std::vector<GpuInfo> listGpus() {
  std::vector<GpuInfo> v; ComPtr<IDXGIFactory1> f; if (FAILED(CreateDXGIFactory1(IID_PPV_ARGS(&f)))) return v;
  ComPtr<IDXGIAdapter1> a;
  for (UINT i = 0; f->EnumAdapters1(i, a.ReleaseAndGetAddressOf()) == S_OK; i++) {
    DXGI_ADAPTER_DESC1 d{}; a->GetDesc1(&d);
    const char* n = d.VendorId == 0x1002 || d.VendorId == 0x1022 ? "amd" : d.VendorId == 0x10DE ? "nvidia" : d.VendorId == 0x8086 ? "intel" : "autre";
    v.push_back({ a, utf8(d.Description), n, d.VendorId, d.DedicatedVideoMemory, (d.Flags & DXGI_ADAPTER_FLAG_SOFTWARE) != 0 });
  }
  return v;
}
GpuInfo pickGpu(const std::string& want, HWND target, std::string& note) {
  auto all = listGpus(); if (all.empty()) fail("Aucune carte graphique compatible DirectX 11 détectée.");
  if (want != "auto") {
    GpuInfo* best = nullptr; for (auto& g : all) if (!g.software && g.vendor == want && (!best || g.vram > best->vram)) best = &g;
    if (best) return *best;
  }
  GpuInfo* pick = nullptr; HMONITOR m = target ? MonitorFromWindow(target, MONITOR_DEFAULTTOPRIMARY) : nullptr;
  if (m) for (auto& g : all) { ComPtr<IDXGIOutput> o; for (UINT i = 0; !pick && !g.software && g.adapter->EnumOutputs(i, o.ReleaseAndGetAddressOf()) == S_OK; i++) { DXGI_OUTPUT_DESC d; if (SUCCEEDED(o->GetDesc(&d)) && d.Monitor == m) pick = &g; } }
  if (!pick) for (auto& g : all) if (!g.software) { pick = &g; break; }
  if (!pick) pick = &all[0];
  if (want != "auto") note = "Carte " + std::string(want == "amd" ? "AMD" : want == "nvidia" ? "NVIDIA" : "Intel") + " introuvable sur ce PC : utilisation de « " + pick->name + " ».";
  return *pick;
}

void GpuTimer::init(ID3D11Device* d) {
  q.clear(); q.resize(16); head = 0;
  for (auto& x : q) { D3D11_QUERY_DESC a{ D3D11_QUERY_TIMESTAMP_DISJOINT, 0 }, b{ D3D11_QUERY_TIMESTAMP, 0 }; d->CreateQuery(&a, &x.dj); d->CreateQuery(&b, &x.a); d->CreateQuery(&b, &x.b); }
}
void GpuTimer::begin(ID3D11DeviceContext* c) { auto& x = q[head]; if (!x.dj || x.used) return; c->Begin(x.dj.Get()); c->End(x.a.Get()); }
void GpuTimer::end(ID3D11DeviceContext* c) { auto& x = q[head]; if (!x.dj || x.used) return; c->End(x.b.Get()); c->End(x.dj.Get()); x.used = true; head = (head + 1) % q.size(); }
void GpuTimer::poll(ID3D11DeviceContext* c) {
  for (auto& x : q) if (x.used) {
    D3D11_QUERY_DATA_TIMESTAMP_DISJOINT d; UINT64 a, b;
    if (c->GetData(x.dj.Get(), &d, sizeof d, D3D11_ASYNC_GETDATA_DONOTFLUSH) != S_OK) continue;
    if (c->GetData(x.a.Get(), &a, 8, 0) == S_OK && c->GetData(x.b.Get(), &b, 8, 0) == S_OK && !d.Disjoint && b > a) { double v = (b - a) * 1000.0 / d.Frequency; last = last ? last * 0.9 + v * 0.1 : v; }
    x.used = false;
  }
}

void Engine::init(IDXGIAdapter* adapter, bool warp) {
  D3D_FEATURE_LEVEL want[] = { D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0 }, got;
  D3D_DRIVER_TYPE ty = warp ? D3D_DRIVER_TYPE_WARP : adapter ? D3D_DRIVER_TYPE_UNKNOWN : D3D_DRIVER_TYPE_HARDWARE;
  HRESULT hr = D3D11CreateDevice(warp ? nullptr : adapter, ty, nullptr, D3D11_CREATE_DEVICE_BGRA_SUPPORT, want, 2, D3D11_SDK_VERSION, &dev, &got, &ctx);
  if (hr == E_INVALIDARG) hr = D3D11CreateDevice(warp ? nullptr : adapter, ty, nullptr, D3D11_CREATE_DEVICE_BGRA_SUPPORT, want + 1, 1, D3D11_SDK_VERSION, &dev, &got, &ctx);
  check(hr, "Impossible d'initialiser DirectX 11 sur cette carte");
  ComPtr<ID3D10Multithread> mt; if (SUCCEEDED(ctx.As(&mt)) || SUCCEEDED(dev.As(&mt))) mt->SetMultithreadProtected(TRUE);
#define CS(n, v) check(dev->CreateComputeShader(cso_##n, cso_##n##_end - cso_##n, nullptr, v.ReleaseAndGetAddressOf()), "Shader " #n)
  CS(CSDown, csDown); CS(CSFlow, csFlow); CS(CSProp, csProp); CS(CSGlobal, csGlobal); CS(CSOcc, csOcc); CS(CSSplat, csSplat); CS(CSRefine, csRefine); CS(CSClean, csClean); CS(CSDiff, csDiff);
  check(dev->CreateVertexShader(cso_VSFull, cso_VSFull_end - cso_VSFull, nullptr, &vs), "Shader VSFull"); check(dev->CreatePixelShader(cso_PSFinal, cso_PSFinal_end - cso_PSFinal, nullptr, &ps), "Shader PSFinal"); check(dev->CreatePixelShader(cso_PSCrop, cso_PSCrop_end - cso_PSCrop, nullptr, &psCrop), "Shader PSCrop");
  D3D11_BUFFER_DESC bd{ sizeof(CB), D3D11_USAGE_DYNAMIC, D3D11_BIND_CONSTANT_BUFFER, D3D11_CPU_ACCESS_WRITE, 0, 0 }; check(dev->CreateBuffer(&bd, nullptr, &cb), "Constantes");
  D3D11_SAMPLER_DESC sd{}; sd.Filter = D3D11_FILTER_MIN_MAG_MIP_LINEAR; sd.AddressU = sd.AddressV = sd.AddressW = D3D11_TEXTURE_ADDRESS_CLAMP; sd.MaxLOD = D3D11_FLOAT32_MAX; sd.ComparisonFunc = D3D11_COMPARISON_NEVER; sd.MaxAnisotropy = 1; check(dev->CreateSamplerState(&sd, &lin), "Filtre");
  D3D11_RASTERIZER_DESC rd{}; rd.FillMode = D3D11_FILL_SOLID; rd.CullMode = D3D11_CULL_NONE; rd.DepthClipEnable = TRUE; check(dev->CreateRasterizerState(&rd, &rs), "Rasterizer");
  flowTimer.init(dev.Get()); genTimer.init(dev.Get());
}

Tex Engine::make(UINT w, UINT h, DXGI_FORMAT f, UINT bind) {
  Tex x; x.w = w; x.h = h; D3D11_TEXTURE2D_DESC d{}; d.Width = w; d.Height = h; d.MipLevels = d.ArraySize = 1; d.Format = f; d.SampleDesc.Count = 1; d.BindFlags = bind;
  check(dev->CreateTexture2D(&d, nullptr, &x.t), "Mémoire vidéo insuffisante");
  if (bind & D3D11_BIND_SHADER_RESOURCE) check(dev->CreateShaderResourceView(x.t.Get(), nullptr, &x.srv), "SRV");
  if (bind & D3D11_BIND_UNORDERED_ACCESS) check(dev->CreateUnorderedAccessView(x.t.Get(), nullptr, &x.uav), "UAV");
  if (bind & D3D11_BIND_RENDER_TARGET) check(dev->CreateRenderTargetView(x.t.Get(), nullptr, &x.rtv), "RTV");
  return x;
}
void Engine::resize(UINT w, UINT h, Quality q) {
  W = w; H = h; cur = 0; lumaPending = false; lv.clear(); unbind();
  const UINT rw = D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_UNORDERED_ACCESS;
  UINT target = q == Quality::High ? 720 : q == Quality::Balanced ? 540 : q == Quality::Perf ? 360 : 200; double s = std::min(1.0, (double)target / std::min(w, h));
  UINT lw = std::max(32u, (UINT)std::lround(w * s)) & ~7u, lh = std::max(32u, (UINT)std::lround(h * s)) & ~7u;
  for (auto& c : col) c = make(w, h, DXGI_FORMAT_B8G8R8A8_UNORM, D3D11_BIND_SHADER_RESOURCE | D3D11_BIND_RENDER_TARGET);
  const DXGI_FORMAT F = DXGI_FORMAT_R16G16B16A16_FLOAT; flowLevels = 0; hasPrev = false;
  for (int extra = 0; extra < 2;) { // deux niveaux de plus que le flux : couleur moyenne des cellules 4x4
    Level l; l.w = lw; l.h = lh; l.gw = (lw + 3) / 4; l.gh = (lh + 3) / 4; for (auto& x : l.img) x = make(lw, lh, DXGI_FORMAT_R8G8B8A8_UNORM, rw);
    if (flowLevels == (int)lv.size() && !(flowLevels && std::min(lv.back().w, lv.back().h) < 32)) { for (auto& d : l.f) for (auto& x : d) x = make(l.gw, l.gh, F, rw); flowLevels++; } else extra++;
    lv.push_back(l); lw = std::max(1u, (lw + 1) / 2); lh = std::max(1u, (lh + 1) / 2);
  }
  for (auto& x : occ) x = make(lv[0].gw, lv[0].gh, F, rw); for (auto& x : splat) x = make(lv[0].gw, lv[0].gh, DXGI_FORMAT_R32_UINT, rw); for (auto& x : midT) x = make(lv[0].w / 2, lv[0].h / 2, F, rw);
  global = make(1, 1, DXGI_FORMAT_R32G32B32A32_FLOAT, rw); diff = make(1, 1, DXGI_FORMAT_R32_UINT, rw);
  D3D11_TEXTURE2D_DESC d; diff.t->GetDesc(&d); d.BindFlags = 0; d.Usage = D3D11_USAGE_STAGING; d.CPUAccessFlags = D3D11_CPU_ACCESS_READ; check(dev->CreateTexture2D(&d, nullptr, diffRead.ReleaseAndGetAddressOf()), "Lecture");
}
Engine::CB Engine::base() {
  CB c{}; c.l0[0] = lv[0].w; c.l0[1] = lv[0].h; c.lvl[0] = lv[0].w; c.lvl[1] = lv[0].h; c.grid[0] = lv[0].gw; c.grid[1] = lv[0].gh; c.mid[0] = midT[0].w; c.mid[1] = midT[0].h; c.dir = 1;
  c.t = 1; memcpy(c.osd, osd, sizeof osd); c.full[0] = (float)W; c.full[1] = (float)H; return c;
}
void Engine::set(const CB& c) { D3D11_MAPPED_SUBRESOURCE m; if (SUCCEEDED(ctx->Map(cb.Get(), 0, D3D11_MAP_WRITE_DISCARD, 0, &m))) { memcpy(m.pData, &c, sizeof c); ctx->Unmap(cb.Get(), 0); } }
void Engine::unbind() { ID3D11ShaderResourceView* n[7]{}; ID3D11UnorderedAccessView* u[2]{}; ctx->CSSetUnorderedAccessViews(0, 2, u, nullptr); ctx->CSSetShaderResources(0, 7, n); ctx->PSSetShaderResources(0, 7, n); ctx->OMSetRenderTargets(0, nullptr, nullptr);
  ID3D11Buffer* z = nullptr; ctx->PSSetConstantBuffers(0, 1, &z); ctx->CSSetConstantBuffers(0, 1, &z); } // relie a chaque passe : certaines couches (Wine) gardent sinon d'anciennes valeurs
void Engine::run(ID3D11ComputeShader* s, std::initializer_list<ID3D11ShaderResourceView*> in, std::initializer_list<ID3D11UnorderedAccessView*> out, UINT w, UINT h) {
  unbind(); ctx->CSSetShader(s, nullptr, 0); ctx->CSSetConstantBuffers(0, 1, cb.GetAddressOf()); ctx->CSSetSamplers(0, 1, lin.GetAddressOf());
  ctx->CSSetShaderResources(0, (UINT)in.size(), in.begin()); ctx->CSSetUnorderedAccessViews(0, (UINT)out.size(), out.begin(), nullptr); ctx->Dispatch((w + 7) / 8, (h + 7) / 8, 1);
}
void Engine::pyramid(int i) {
  CB c = base(); for (size_t l = 0; l < lv.size(); l++) { c.lvl[0] = lv[l].w; c.lvl[1] = lv[l].h; set(c); run(csDown.Get(), { l ? lv[l - 1].img[i].srv.Get() : col[i].srv.Get() }, { lv[l].img[i].uav.Get() }, lv[l].w, lv[l].h); }
}
void Engine::capture(ID3D11Texture2D* src, UINT sw, UINT sh, float x, float y, float w, float h) {
  if (w == (float)W && h == (float)H) { D3D11_BOX b{ (UINT)x, (UINT)y, 0, (UINT)x + W, (UINT)y + H, 1 }; ctx->CopySubresourceRegion(incoming(), 0, 0, 0, 0, src, 0, &b); return; }
  ComPtr<ID3D11ShaderResourceView> v; if (FAILED(dev->CreateShaderResourceView(src, nullptr, &v))) return; CB c = base(); c.crop[0] = x / sw; c.crop[1] = y / sh; c.crop[2] = w / sw; c.crop[3] = h / sh; set(c); unbind();
  draw(psCrop.Get(), col[cur ^ 1].rtv.Get(), { v.Get() });
}
void Engine::draw(ID3D11PixelShader* p, ID3D11RenderTargetView* rtv, std::initializer_list<ID3D11ShaderResourceView*> in) {
  D3D11_VIEWPORT vp{ 0, 0, (float)W, (float)H, 0, 1 }; ctx->RSSetViewports(1, &vp); ctx->RSSetState(rs.Get()); ctx->OMSetRenderTargets(1, &rtv, nullptr); ctx->PSSetShaderResources(0, (UINT)in.size(), in.begin());
  ctx->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST); ctx->IASetInputLayout(nullptr); ctx->VSSetShader(vs.Get(), nullptr, 0); ctx->PSSetShader(p, nullptr, 0);
  ctx->PSSetConstantBuffers(0, 1, cb.GetAddressOf()); ctx->PSSetSamplers(0, 1, lin.GetAddressOf()); ctx->Draw(3, 0); unbind();
}
bool Engine::incomingIsDuplicate() {
  int i = cur ^ 1; pyramid(i); lumaPending = true; auto& l = lv[1];
  UINT z[4]{}; ctx->ClearUnorderedAccessViewUint(diff.uav.Get(), z); CB c = base(); c.lvl[0] = l.w; c.lvl[1] = l.h; set(c);
  run(csDiff.Get(), { l.img[0].srv.Get(), l.img[1].srv.Get() }, { nullptr, diff.uav.Get() }, l.w, l.h); unbind();
  ctx->CopyResource(diffRead.Get(), diff.t.Get()); D3D11_MAPPED_SUBRESOURCE m; if (FAILED(ctx->Map(diffRead.Get(), 0, D3D11_MAP_READ, 0, &m))) return false;
  UINT v = *(UINT*)m.pData; ctx->Unmap(diffRead.Get(), 0); return v < 300; // ~ 1 niveau sur 255
}
void Engine::fence() { D3D11_QUERY_DESC d{ D3D11_QUERY_EVENT, 0 }; ComPtr<ID3D11Query> q; if (SUCCEEDED(dev->CreateQuery(&d, &q))) { ctx->End(q.Get()); fences.push_back(q); } ctx->Flush(); }
int Engine::pending() { BOOL b; while (!fences.empty() && ctx->GetData(fences.front().Get(), &b, sizeof b, D3D11_ASYNC_GETDATA_DONOTFLUSH) != S_FALSE) fences.pop_front(); return (int)fences.size(); }
void Engine::push() { cur ^= 1; if (!lumaPending) pyramid(cur); lumaPending = false; unbind(); }
void Engine::field(int d) { // d = 0 : champ B, 1 : champ A
  int p = d ? cur ^ 1 : cur, q = p ^ 1; CB c = base(); c.dir = d ? -1.0f : 1.0f;
  for (int l = flowLevels - 1; l >= 0; l--) {
    auto& x = lv[l]; Level* up = l + 1 < flowLevels ? &lv[l + 1] : nullptr; auto& f = x.f[d]; std::swap(f[0], f[2]); // f[2] = resultat precedent
    c.lvl[0] = x.w; c.lvl[1] = x.h; c.grid[0] = x.gw; c.grid[1] = x.gh; c.cgrid[0] = up ? up->gw : 0; c.cgrid[1] = up ? up->gh : 0; c.pad = 2; set(c); auto cell = lv[l + 2].img[p].srv.Get();
    run(csFlow.Get(), { x.img[q].srv.Get(), x.img[p].srv.Get(), up ? up->f[d][0].srv.Get() : nullptr, nullptr, hasPrev ? f[2].srv.Get() : nullptr }, { f[0].uav.Get() }, x.gw, x.gh);
    if (l == 0) { std::swap(f[0], f[1]); } else run(csProp.Get(), { x.img[q].srv.Get(), x.img[p].srv.Get(), f[0].srv.Get(), cell }, { f[1].uav.Get() }, x.gw, x.gh);
    c.pad = 1; set(c); run(csProp.Get(), { x.img[q].srv.Get(), x.img[p].srv.Get(), f[1].srv.Get(), cell }, { f[0].uav.Get() }, x.gw, x.gh);
  }
}
void Engine::computeFlow() {
  flowTimer.begin(ctx.Get()); field(0); field(1); hasPrev = true; auto& x = lv[0]; CB c = base(); set(c);
  run(csGlobal.Get(), { nullptr, nullptr, x.f[0][0].srv.Get() }, { global.uav.Get() }, 1, 1);
  run(csOcc.Get(), { nullptr, nullptr, x.f[0][0].srv.Get(), x.f[1][0].srv.Get() }, { occ[0].uav.Get() }, x.gw, x.gh);
  c.dir = -1; set(c); run(csOcc.Get(), { nullptr, nullptr, x.f[1][0].srv.Get(), x.f[0][0].srv.Get() }, { occ[1].uav.Get() }, x.gw, x.gh); unbind(); flowTimer.end(ctx.Get());
}
void Engine::render(ID3D11RenderTargetView* rtv, float t) {
  int a = cur ^ 1, b = cur; CB c = base(); c.t = t; bool real = t == 1.0f; c.flags = (real ? 1 : 0) | (osdSrv ? 2 : 0);
  if (!real) {
    genTimer.begin(ctx.Get()); UINT ff[4] = { ~0u, ~0u, ~0u, ~0u }; unbind(); auto& x = lv[0];
    for (int d = 0; d < 2; d++) { ctx->ClearUnorderedAccessViewUint(splat[d].uav.Get(), ff); c.dir = d ? -1.0f : 1.0f; set(c); run(csSplat.Get(), { nullptr, nullptr, occ[d].srv.Get(), global.srv.Get() }, { nullptr, splat[d].uav.Get() }, x.gw, x.gh); }
    run(csRefine.Get(), { x.img[a].srv.Get(), x.img[b].srv.Get(), occ[0].srv.Get(), global.srv.Get(), splat[0].srv.Get(), splat[1].srv.Get(), occ[1].srv.Get() }, { midT[1].uav.Get() }, midT[0].w, midT[0].h);
    run(csClean.Get(), { x.img[a].srv.Get(), x.img[b].srv.Get(), midT[1].srv.Get() }, { midT[0].uav.Get() }, midT[0].w, midT[0].h);
  } else set(c);
  unbind(); draw(ps.Get(), rtv, { col[a].srv.Get(), col[b].srv.Get(), midT[0].srv.Get(), global.srv.Get(), nullptr, osdSrv.Get() }); if (!real) genTimer.end(ctx.Get());
}
