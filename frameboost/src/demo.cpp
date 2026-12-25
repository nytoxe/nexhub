// Fenetre de demonstration a FPS fixe : permet de voir l'effet (et de tester) sans jeu.
#include "common.h"
static LRESULT CALLBACK proc(HWND w, UINT m, WPARAM a, LPARAM b) { if (m == WM_DESTROY || (m == WM_KEYDOWN && a == VK_ESCAPE)) { PostQuitMessage(0); return 0; } if (m == WM_ERASEBKGND) return 1; return DefWindowProcW(w, m, a, b); }
int demo(int fps, double seconds, int W, int H) {
  WNDCLASSW c{}; c.lpfnWndProc = proc; c.hInstance = GetModuleHandleW(nullptr); c.lpszClassName = L"FrameBoostDemo"; c.hCursor = LoadCursorW(nullptr, IDC_ARROW); RegisterClassW(&c);
  RECT r{ 0, 0, W, H }; AdjustWindowRect(&r, WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU, FALSE); wchar_t title[96]; swprintf(title, 96, L"FrameBoost - Démo %d FPS (Échap pour fermer)", fps);
  HWND w = CreateWindowExW(0, L"FrameBoostDemo", title, WS_OVERLAPPED | WS_CAPTION | WS_SYSMENU | WS_VISIBLE, 60, 60, r.right - r.left, r.bottom - r.top, nullptr, nullptr, c.hInstance, nullptr); SetForegroundWindow(w);
  HDC dc = GetDC(w), bg = CreateCompatibleDC(dc), bk = CreateCompatibleDC(dc); const int BW = 1600; HBITMAP b1 = CreateCompatibleBitmap(dc, BW + W, H), b2 = CreateCompatibleBitmap(dc, W, H); SelectObject(bg, b1); SelectObject(bk, b2);
  auto rect = [](HDC d, int x, int y, int x2, int y2, COLORREF col) { RECT q{ x, y, x2, y2 }; HBRUSH h = CreateSolidBrush(col); FillRect(d, &q, h); DeleteObject(h); };
  for (int y = 0; y < H; y++) rect(bg, 0, y, BW + W, y + 1, RGB(20 + y * 60 / H, 16 + y * 20 / H, 60 + y * 60 / H)); srand(7);
  for (int rep = 0; rep < 3; rep++) { srand(7); for (int x = rep * BW; x < (rep + 1) * BW && x < BW + W;) { int bw = 60 + rand() % 90, bh = H / 5 + rand() % (H / 2), sh = 30 + rand() % 50; bw = std::min(bw, (rep + 1) * BW - x); rect(bg, x, H - bh, x + bw - 4, H, RGB(sh, sh, sh + 25)); for (int wy = H - bh + 12; wy < H - 12; wy += 22) for (int wx = x + 8; wx < x + bw - 16; wx += 18) if (rand() % 3) rect(bg, wx, wy, wx + 8, wy + 11, RGB(250, 210, 110)); x += bw; } }
  HFONT font = CreateFontW(26, 0, 0, 0, FW_BOLD, 0, 0, 0, DEFAULT_CHARSET, 0, 0, ANTIALIASED_QUALITY, 0, L"Segoe UI"); SelectObject(bk, font); SetBkMode(bk, TRANSPARENT);
  double t0 = nowMs(), next = t0; timeBeginPeriod(1); wchar_t txt[64]; swprintf(txt, 64, L"Vie 100   Démo %d FPS", fps);
  for (long n = 0;; n++) {
    MSG m; while (PeekMessageW(&m, nullptr, 0, 0, PM_REMOVE)) { if (m.message == WM_QUIT) return 0; TranslateMessage(&m); DispatchMessageW(&m); }
    if (seconds > 0 && nowMs() - t0 > seconds * 1000) return 0;
    double s = (double)n / fps; int off = (int)(s * 420) % BW; BitBlt(bk, 0, 0, W, H, bg, off, 0, SRCCOPY);
    int bx = W / 2 + (int)(std::sin(s * 2) * W * 0.3), by = H / 2 + (int)(std::cos(s * 3) * H * 0.15); HBRUSH h = CreateSolidBrush(RGB(34, 211, 238)); HGDIOBJ o = SelectObject(bk, h); Ellipse(bk, bx - 45, by - 45, bx + 45, by + 45); SelectObject(bk, o); DeleteObject(h);
    SetTextColor(bk, RGB(255, 255, 255)); TextOutW(bk, 24, H - 48, txt, (int)wcslen(txt)); BitBlt(dc, 0, 0, W, H, bk, 0, 0, SRCCOPY); GdiFlush();
    next += 1000.0 / fps; double wait = next - nowMs(); if (wait > 0) Sleep((DWORD)wait); else if (wait < -200) next = nowMs();
  }
}
