#!/usr/bin/env bash
# Compile le moteur (MinGW-w64, sous Linux ou MSYS2) -> bin/FrameBoost.exe, sans aucune DLL a livrer.
#   ./build.sh            : exe seul (shaders deja compiles dans src/cso)
#   ./build.sh --shaders  : recompile aussi src/shaders.hlsl. Hors Windows, definir RUN (ex. RUN=wine) et avoir le vrai d3dcompiler_47.dll.
set -euo pipefail
cd "$(dirname "$0")/src"
CXX="${CXX:-x86_64-w64-mingw32-g++-posix}"
if [ "${1:-}" = "--shaders" ]; then
  T="${SHADERC_DIR:-$(mktemp -d)}"; "$CXX" -O2 -s -static ../tools/shaderc.cpp -o "$T/shaderc.exe" -ld3dcompiler_47; cp shaders.hlsl "$T/"; mkdir -p cso; pids=()
  for e in CSDown CSFlow CSProp CSGlobal CSOcc CSSplat CSRefine CSClean CSDiff VSFull PSFinal PSCrop; do
    case $e in VS*) p=vs_5_0;; PS*) p=ps_5_0;; *) p=cs_5_0;; esac
    (cd "$T" && rm -f $e.cso && ${RUN:-} ./shaderc.exe shaders.hlsl $e $p $e.cso 2>&1 | grep -i "error" || true) & pids+=($!)
  done
  for p in "${pids[@]}"; do wait "$p"; done
  for e in CSDown CSFlow CSProp CSGlobal CSOcc CSSplat CSRefine CSClean CSDiff VSFull PSFinal PSCrop; do [ -s "$T/$e.cso" ] || { echo "Shader $e : echec"; exit 1; }; cp "$T/$e.cso" cso/; done
  sha256sum shaders.hlsl | cut -d' ' -f1 > cso/source.sha256
fi
[ "$(sha256sum shaders.hlsl | cut -d' ' -f1)" = "$(cat cso/source.sha256)" ] || { echo "shaders.hlsl a change : lancer ./build.sh --shaders"; exit 1; }
"${WINDRES:-x86_64-w64-mingw32-windres}" app.rc -O coff -o ../bin/app.o
"$CXX" -std=c++17 -O2 -s -Wall -Wno-unknown-pragmas -Wno-misleading-indentation -Wno-missing-field-initializers -D_WIN32_WINNT=0x0A00 -DWINVER=0x0A00 -DNTDDI_VERSION=0x0A000008 -DUNICODE -D_UNICODE \
  -static main.cpp engine.cpp selftest.cpp demo.cpp autoconf.cpp gui.cpp ../bin/app.o -o ../bin/FrameBoost.exe \
  -ld3d11 -ldxgi -ldcomp -ldwmapi -lruntimeobject -lwinmm -lgdi32 -luser32 -lole32 -luuid -lshell32 -lgdiplus -lcomctl32 -mwindows
rm -f ../bin/app.o; ls -l ../bin/FrameBoost.exe
