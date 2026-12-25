// FrameBoost — moteur GPU : estimation de mouvement + generation d'images. Aucune dependance a la fenetre.
#pragma once
#include "common.h"

struct Tex { ComPtr<ID3D11Texture2D> t; ComPtr<ID3D11ShaderResourceView> srv; ComPtr<ID3D11UnorderedAccessView> uav; ComPtr<ID3D11RenderTargetView> rtv; UINT w = 0, h = 0; };
enum class Quality { Tiny /* tests sans carte graphique */, Perf, Balanced, High };
struct GpuInfo { ComPtr<IDXGIAdapter1> adapter; std::string name, vendor; UINT vendorId; SIZE_T vram; bool software; };

std::vector<GpuInfo> listGpus();
/** Choisit la carte demandee (amd / nvidia / intel / auto / warp). note recoit un avertissement si elle est absente. */
GpuInfo pickGpu(const std::string& want, HWND target, std::string& note);

/** Chronometre GPU non bloquant (requetes d'horodatage). */
class GpuTimer {
  struct Q { ComPtr<ID3D11Query> dj, a, b; bool used = false; }; std::vector<Q> q; size_t head = 0; double last = 0;
public:
  void init(ID3D11Device* d); void begin(ID3D11DeviceContext* c); void end(ID3D11DeviceContext* c); void poll(ID3D11DeviceContext* c); double ms() const { return last; }
};

class Engine {
public:
  ComPtr<ID3D11Device> dev; ComPtr<ID3D11DeviceContext> ctx; GpuTimer flowTimer, genTimer;
  void init(IDXGIAdapter* adapter, bool warp = false);
  void resize(UINT w, UINT h, Quality q);
  /** Texture ou copier la nouvelle image avant push(). */
  ID3D11Texture2D* incoming() { return col[cur ^ 1].t.Get(); }
  /** Copie une image capturee (rectangle source en pixels) dans incoming(), avec mise a l'echelle si les tailles different. */
  void capture(ID3D11Texture2D* src, UINT sw, UINT sh, float x, float y, float w, float h);
  void forget() { hasPrev = false; } // apres une pause : ne pas reutiliser l'ancien mouvement
  /** Valide l'image copiee dans incoming() : elle devient B, l'ancienne B devient A. */
  void push();
  /** Vrai si l'image recue dans incoming() est identique a B (image en double). Attend le GPU. */
  bool incomingIsDuplicate();
  /** Marque la fin d'un lot de calcul ; pending() = lots que la carte n'a pas encore finis. */
  void fence(); int pending();
  void computeFlow();                                     // mouvement A -> B
  void render(ID3D11RenderTargetView* rtv, float t);      // t = 1 : vraie image B
  void setOsd(ID3D11ShaderResourceView* srv, float x0, float y0, float x1, float y1) { osdSrv = srv; osd[0] = x0; osd[1] = y0; osd[2] = x1; osd[3] = y1; }
  Tex make(UINT w, UINT h, DXGI_FORMAT f, UINT bind);
  UINT width() const { return W; } UINT height() const { return H; }
private:
  struct alignas(16) CB { UINT l0[2], lvl[2], grid[2], cgrid[2], mid[2]; float t; UINT flags; float osd[4]; float full[2], dir, pad; float crop[4]; };
  struct Level { UINT w, h, gw, gh; Tex img[2], f[2][3]; /* champ B / A : resultat, tampon, resultat precedent */ };
  UINT W = 0, H = 0; int cur = 0; bool lumaPending = false;
  std::vector<Level> lv; Tex col[2], occ[2], splat[2], midT[2], global, diff; ComPtr<ID3D11Texture2D> diffRead;
  ComPtr<ID3D11Buffer> cb; ComPtr<ID3D11SamplerState> lin; ComPtr<ID3D11VertexShader> vs; ComPtr<ID3D11PixelShader> ps, psCrop; ComPtr<ID3D11RasterizerState> rs;
  ComPtr<ID3D11ComputeShader> csDown, csFlow, csProp, csGlobal, csOcc, csSplat, csRefine, csClean, csDiff;
  ComPtr<ID3D11ShaderResourceView> osdSrv; float osd[4]{}; std::deque<ComPtr<ID3D11Query>> fences;
  void pyramid(int i); int flowLevels = 0; bool hasPrev = false; void field(int d); CB base(); void set(const CB& c); void unbind();
  void draw(ID3D11PixelShader* p, ID3D11RenderTargetView* rtv, std::initializer_list<ID3D11ShaderResourceView*> in);
  void run(ID3D11ComputeShader* s, std::initializer_list<ID3D11ShaderResourceView*> in, std::initializer_list<ID3D11UnorderedAccessView*> out, UINT w, UINT h);
};
