// Outil de build : compile un point d'entree HLSL en bytecode (shaderc.exe fichier.hlsl Entree profil sortie.cso).
#include <windows.h>
#include <d3dcompiler.h>
#include <cstdio>
#include <vector>
int main(int c, char** v) {
  if (c < 5) return 1; FILE* f = fopen(v[1], "rb"); if (!f) return 1; std::vector<char> s; int ch; while ((ch = fgetc(f)) != EOF) s.push_back((char)ch); fclose(f);
  ID3DBlob *b = nullptr, *e = nullptr; HRESULT h = D3DCompile(s.data(), s.size(), v[1], nullptr, nullptr, v[2], v[3], D3DCOMPILE_OPTIMIZATION_LEVEL3, 0, &b, &e);
  if (e) fprintf(stderr, "%s\n", (const char*)e->GetBufferPointer()); if (FAILED(h)) return 2;
  f = fopen(v[4], "wb"); if (!f) return 1; fwrite(b->GetBufferPointer(), 1, b->GetBufferSize(), f); fclose(f); return 0;
}
