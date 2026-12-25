#!/usr/bin/env bash
# Compile la sonde (MinGW-w64, sous Linux ou MSYS2) -> bin/nvbridge-probe.exe, sans DLL a livrer.
set -euo pipefail
cd "$(dirname "$0")"
"${CXX:-x86_64-w64-mingw32-g++-posix}" -std=c++17 -O2 -s -Wall -Wextra -Wno-unknown-pragmas -Wno-missing-field-initializers -Wno-cast-function-type -Wno-misleading-indentation -municode \
  -D_WIN32_WINNT=0x0A00 -DWINVER=0x0A00 -DUNICODE -D_UNICODE -static probe.cpp -o bin/nvbridge-probe.exe -ldxgi -ld3d12 -ld3d11 -luuid -lole32
ls -l bin/nvbridge-probe.exe
