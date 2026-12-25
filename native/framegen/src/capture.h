// Capture d'une fenetre par Windows Graphics Capture (Windows 10 1903+). Aucune injection dans le jeu.
// Interfaces WinRT declarees a la main : absentes ou incompletes dans les en-tetes MinGW.
#pragma once
#include "common.h"
#include <inspectable.h>
#include <roapi.h>
#include <winstring.h>
#include <dwmapi.h>
#include <atomic>

namespace wgc {
struct Size { INT32 w, h; };
#define WIID(n, s) struct __declspec(uuid(s)) n
struct IFrame : IInspectable { virtual HRESULT STDMETHODCALLTYPE get_Surface(IInspectable**) = 0; virtual HRESULT STDMETHODCALLTYPE get_SystemRelativeTime(INT64*) = 0; virtual HRESULT STDMETHODCALLTYPE get_ContentSize(Size*) = 0; };
struct ISession : IInspectable { virtual HRESULT STDMETHODCALLTYPE StartCapture() = 0; };
struct IBoolProp : IInspectable { virtual HRESULT STDMETHODCALLTYPE get(boolean*) = 0; virtual HRESULT STDMETHODCALLTYPE put(boolean) = 0; };   // Session2 (curseur) et Session3 (bordure)
struct ISpanProp : IInspectable { virtual HRESULT STDMETHODCALLTYPE get(INT64*) = 0; virtual HRESULT STDMETHODCALLTYPE put(INT64) = 0; };       // Session5 (intervalle minimal)
struct IItem : IInspectable { virtual HRESULT STDMETHODCALLTYPE get_DisplayName(HSTRING*) = 0; virtual HRESULT STDMETHODCALLTYPE get_Size(Size*) = 0; };
struct IPool : IInspectable {
  virtual HRESULT STDMETHODCALLTYPE Recreate(IInspectable* dev, INT32 fmt, INT32 n, Size s) = 0; virtual HRESULT STDMETHODCALLTYPE TryGetNextFrame(IFrame**) = 0;
  virtual HRESULT STDMETHODCALLTYPE add_FrameArrived(IUnknown* h, INT64* tok) = 0; virtual HRESULT STDMETHODCALLTYPE remove_FrameArrived(INT64 tok) = 0;
  virtual HRESULT STDMETHODCALLTYPE CreateCaptureSession(IItem*, ISession**) = 0;
};
struct IPoolStatics2 : IInspectable { virtual HRESULT STDMETHODCALLTYPE CreateFreeThreaded(IInspectable* dev, INT32 fmt, INT32 n, Size s, IPool**) = 0; };
struct IItemInterop : IUnknown { virtual HRESULT STDMETHODCALLTYPE CreateForWindow(HWND, REFIID, void**) = 0; virtual HRESULT STDMETHODCALLTYPE CreateForMonitor(HMONITOR, REFIID, void**) = 0; };
struct IDxgiAccess : IUnknown { virtual HRESULT STDMETHODCALLTYPE GetInterface(REFIID, void**) = 0; };
struct IClosable : IInspectable { virtual HRESULT STDMETHODCALLTYPE Close() = 0; };
static const GUID IID_Item = { 0x79c3f95b, 0x31f7, 0x4ec2, { 0xa4, 0x64, 0x63, 0x2e, 0xf5, 0xd3, 0x07, 0x60 } }, IID_ItemInterop = { 0x3628e81b, 0x3cac, 0x4c60, { 0xb7, 0xf4, 0x23, 0xce, 0x0e, 0x0c, 0x33, 0x56 } },
  IID_PoolStatics2 = { 0x589b103f, 0x6bbc, 0x5df5, { 0xa9, 0x91, 0x02, 0xe2, 0x8b, 0x3b, 0x66, 0xd5 } }, IID_DxgiAccess = { 0xa9b3d012, 0x3df2, 0x4ee3, { 0xb8, 0xd1, 0x86, 0x95, 0xf4, 0x57, 0xd3, 0xc1 } },
  IID_Session2 = { 0x2c39ae40, 0x7d2e, 0x5044, { 0x80, 0x4e, 0x8b, 0x67, 0x99, 0xd4, 0xcf, 0x9e } }, IID_Session3 = { 0xf2cdd966, 0x22ae, 0x5ea1, { 0x95, 0x96, 0x3a, 0x28, 0x93, 0x44, 0xc3, 0xbe } },
  IID_Session5 = { 0x67c0ea62, 0x1f85, 0x5061, { 0x92, 0x5a, 0x23, 0x9b, 0xe0, 0xac, 0x09, 0xcb } }, IID_Closable = { 0x30d5a829, 0x7fa4, 0x4026, { 0x83, 0xbb, 0xd7, 0x5b, 0xae, 0x4e, 0xa9, 0x9e } },
  IID_Handler = { 0x51a947f7, 0x79cf, 0x5a3e, { 0xa3, 0xa5, 0x12, 0x89, 0xcf, 0xa6, 0xdf, 0xe8 } }, IID_Agile = { 0x94ea2b94, 0xe9cc, 0x49e0, { 0xc0, 0xff, 0xee, 0x64, 0xca, 0x8f, 0x5b, 0x90 } };

/** Signale un evenement Windows a chaque nouvelle image (delegue TypedEventHandler). */
struct Handler final : IUnknown {
  LONG refs = 1; std::atomic<double> arrived{ 0 }; HANDLE ev; explicit Handler(HANDLE e) : ev(e) {}
  HRESULT STDMETHODCALLTYPE QueryInterface(REFIID r, void** p) override { if (r == IID_IUnknown || r == IID_Agile || r == IID_Handler) { *p = this; AddRef(); return S_OK; } *p = nullptr; return E_NOINTERFACE; }
  ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&refs); }
  ULONG STDMETHODCALLTYPE Release() override { LONG n = InterlockedDecrement(&refs); if (!n) delete this; return n; }
  virtual HRESULT STDMETHODCALLTYPE Invoke(IUnknown*, IInspectable*) { arrived = nowMs(); SetEvent(ev); return S_OK; }
};

class Capture {
  ComPtr<IInspectable> dev; ComPtr<IItem> item; ComPtr<IPool> pool; ComPtr<ISession> session; Size size{}; Handler* handler = nullptr; INT64 tok = 0;
  template <class T> static ComPtr<T> factory(const wchar_t* cls, const GUID& iid) { HSTRING h; WindowsCreateString(cls, (UINT32)wcslen(cls), &h); ComPtr<T> f; HRESULT hr = RoGetActivationFactory(h, iid, (void**)f.GetAddressOf()); WindowsDeleteString(h); check(hr, "Capture d'écran indisponible : Windows 10 version 1903 ou plus récent est nécessaire"); return f; }
public:
  HANDLE event = CreateEventW(nullptr, FALSE, FALSE, nullptr); bool polling = false;
  ~Capture() { stop(); CloseHandle(event); }
  void start(ID3D11Device* d, HWND w) {
    ComPtr<IDXGIDevice> dx; check(d->QueryInterface(IID_PPV_ARGS(&dx)), "IDXGIDevice");
    auto mk = (HRESULT(WINAPI*)(IDXGIDevice*, IInspectable**))(void*)GetProcAddress(GetModuleHandleW(L"d3d11.dll"), "CreateDirect3D11DeviceFromDXGIDevice"); if (!mk) fail("Capture d'écran indisponible : Windows 10 version 1903 ou plus récent est nécessaire.");
    check(mk(dx.Get(), &dev), "Liaison DirectX / capture");
    auto ii = factory<IItemInterop>(L"Windows.Graphics.Capture.GraphicsCaptureItem", IID_ItemInterop); auto ps = factory<IPoolStatics2>(L"Windows.Graphics.Capture.Direct3D11CaptureFramePool", IID_PoolStatics2);
    check(ii->CreateForWindow(w, IID_Item, (void**)item.GetAddressOf()), "Cette fenêtre ne peut pas être capturée (jeu en plein écran exclusif ? Passe-le en « Fenêtré sans bordure »)");
    item->get_Size(&size); size.w = std::max(size.w, 1); size.h = std::max(size.h, 1);
    check(ps->CreateFreeThreaded(dev.Get(), 87 /* B8G8R8A8 */, 3, size, &pool), "Création de la capture");
    handler = new Handler(event); if (FAILED(pool->add_FrameArrived(handler, &tok))) polling = true;
    check(pool->CreateCaptureSession(item.Get(), &session), "Session de capture");
    ComPtr<IBoolProp> b; if (SUCCEEDED(session->QueryInterface(IID_Session2, (void**)b.GetAddressOf()))) b->put(0);           // curseur : deja affiche par Windows
    if (SUCCEEDED(session->QueryInterface(IID_Session3, (void**)b.ReleaseAndGetAddressOf()))) b->put(0);                       // pas de bordure jaune (Windows 11)
    ComPtr<ISpanProp> s; if (SUCCEEDED(session->QueryInterface(IID_Session5, (void**)s.GetAddressOf()))) s->put(10000);        // 1 ms : pas de plafond de FPS
    check(session->StartCapture(), "Démarrage de la capture");
  }
  /** Heure a laquelle Windows a livre la derniere image (0 si inconnue). */
  double arrivedMs() const { return handler && !polling ? handler->arrived.load() : 0; }
  /** Derniere image disponible (les plus anciennes sont jetees : jamais de file d'attente). stampMs = heure d'affichage du jeu. */
  bool latest(ComPtr<ID3D11Texture2D>& tex, ComPtr<IFrame>& keep, double& stampMs, int& count) {
    count = 0; ComPtr<IFrame> f, l; while (pool && pool->TryGetNextFrame(f.ReleaseAndGetAddressOf()) == S_OK && f) { release(l); l = f; count++; } if (!l) return false;
    Size s{}; l->get_ContentSize(&s); if ((s.w != size.w || s.h != size.h) && s.w > 0 && s.h > 0) { size = s; release(l); pool->Recreate(dev.Get(), 87, 3, size); return false; }
    ComPtr<IInspectable> sf; ComPtr<IDxgiAccess> ac; if (FAILED(l->get_Surface(&sf)) || FAILED(sf->QueryInterface(IID_DxgiAccess, (void**)ac.GetAddressOf()))) return false;
    if (FAILED(ac->GetInterface(IID_PPV_ARGS(tex.ReleaseAndGetAddressOf())))) return false;
    INT64 ts = 0; l->get_SystemRelativeTime(&ts); stampMs = ts / 10000.0; keep = l; return true;
  }
  static void release(ComPtr<IFrame>& f) { if (!f) return; ComPtr<IClosable> c; if (SUCCEEDED(f->QueryInterface(IID_Closable, (void**)c.GetAddressOf()))) c->Close(); f.Reset(); }
  void stop() {
    if (pool && !polling && handler) pool->remove_FrameArrived(tok); ComPtr<IClosable> c;
    if (session && SUCCEEDED(session->QueryInterface(IID_Closable, (void**)c.GetAddressOf()))) c->Close(); if (pool && SUCCEEDED(pool->QueryInterface(IID_Closable, (void**)c.ReleaseAndGetAddressOf()))) c->Close();
    session.Reset(); pool.Reset(); item.Reset(); dev.Reset(); if (handler) { handler->Release(); handler = nullptr; }
  }
};
}
