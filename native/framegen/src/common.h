// NexHub Frame Gen — outils communs (Win32, JSON, temps).
#pragma once
#ifndef NOMINMAX
#define NOMINMAX
#endif
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <mmsystem.h>
#include <shellapi.h>
#include <wrl/client.h>
#include <d3d11_4.h>
#include <dxgi1_6.h>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdint>
#include <deque>
#include <string>
#include <vector>
using Microsoft::WRL::ComPtr;

inline double nowMs() { static LARGE_INTEGER f = [] { LARGE_INTEGER x; QueryPerformanceFrequency(&x); return x; }(); LARGE_INTEGER c; QueryPerformanceCounter(&c); return c.QuadPart * 1000.0 / f.QuadPart; }
inline std::string utf8(const std::wstring& w) { int n = WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), nullptr, 0, nullptr, nullptr); std::string s(n, 0); WideCharToMultiByte(CP_UTF8, 0, w.c_str(), (int)w.size(), s.data(), n, nullptr, nullptr); return s; }
inline std::string jstr(const std::string& s) { std::string o = "\""; for (unsigned char c : s) { if (c == '"' || c == '\\') { o += '\\'; o += (char)c; } else if (c < 32) o += ' '; else o += (char)c; } return o + "\""; }
inline void emit(const std::string& s) { fputs((s + "\n").c_str(), stdout); fflush(stdout); }
struct Fail { std::string msg; };
inline void fail(const std::string& m) { throw Fail{ m }; }
inline void check(HRESULT hr, const char* what) { if (FAILED(hr)) { char b[256]; snprintf(b, sizeof b, "%s (code 0x%08lX)", what, (unsigned long)hr); fail(b); } }
