#!/usr/bin/env bash
# Compile l'assistant système (MinGW-w64) -> bin/jarvis-helper.exe, sans DLL à livrer.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p ../bin
x86_64-w64-mingw32-g++-posix -std=c++17 -O2 -s -Wall -D_WIN32_WINNT=0x0A00 -DUNICODE -D_UNICODE -static helper.cpp -o ../bin/jarvis-helper.exe \
  -lole32 -loleaut32 -luuid -lwbemuuid -ldxva2 -lpowrprof -lpsapi -lshell32 -lshlwapi -luser32 -ladvapi32
ls -l ../bin/jarvis-helper.exe
