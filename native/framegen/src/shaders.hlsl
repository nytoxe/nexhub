// NexHub Frame Gen — shaders (Direct3D 11, cs_5_0 / ps_5_0). Meme code sur AMD, NVIDIA et Intel.
// Convention : v = mouvement de l'image A (precedente) vers B (derniere), donc A(x - v) ~ B(x).
// t = instant genere : 0 = A, 1 = B ; 0<t<1 interpolation, 1<t<2 extrapolation (aucune attente).
cbuffer C : register(b0) {
  uint2 l0;     // taille de la luminance de travail (niveau 0)
  uint2 lvl;    // taille du niveau en cours
  uint2 grid;   // grille de vecteurs du niveau en cours (1 vecteur / 4x4 px)
  uint2 cgrid;  // grille du niveau plus grossier (0 = aucun)
  uint2 mid;    // grille affinee (l0 / 2)
  float t;
  uint flags;   // 1 = copie directe de B, 2 = afficher le compteur
  float4 osd;   // rectangle du compteur (uv : x0, y0, x1, y1)
  float2 fullSize;
  float2 pad;
};
SamplerState Lin : register(s0);

// ---------- Luminance et pyramide ----------
Texture2D<float4> ColorIn : register(t0);
RWTexture2D<float> LumaOut : register(u0);
[numthreads(8,8,1)] void CSLuma(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= l0)) return;
  float2 p = 1.0 / l0, uv = (id.xy + 0.5) * p, o = p * 0.25;
  float3 c = ColorIn.SampleLevel(Lin, uv + float2(-o.x, -o.y), 0).rgb + ColorIn.SampleLevel(Lin, uv + float2(o.x, -o.y), 0).rgb
           + ColorIn.SampleLevel(Lin, uv + float2(-o.x, o.y), 0).rgb + ColorIn.SampleLevel(Lin, uv + float2(o.x, o.y), 0).rgb;
  LumaOut[id.xy] = dot(c * 0.25, float3(0.299, 0.587, 0.114));
}
Texture2D<float> LumaIn : register(t0);
[numthreads(8,8,1)] void CSDown(uint3 id : SV_DispatchThreadID) { // lvl = taille de sortie
  if (any(id.xy >= lvl)) return;
  float2 p = 1.0 / lvl, uv = (id.xy + 0.5) * p, o = p * 0.35;
  LumaOut[id.xy] = 0.25 * (LumaIn.SampleLevel(Lin, uv + float2(-o.x, -o.y), 0) + LumaIn.SampleLevel(Lin, uv + float2(o.x, -o.y), 0)
                         + LumaIn.SampleLevel(Lin, uv + float2(-o.x, o.y), 0) + LumaIn.SampleLevel(Lin, uv + float2(o.x, o.y), 0));
}

// ---------- Flux optique grossier -> fin (correspondance de blocs 8x8, sous-pixel) ----------
Texture2D<float> LumaA : register(t0);
Texture2D<float> LumaB : register(t1);
Texture2D<float4> FlowIn : register(t2);
RWTexture2D<float4> FlowOut : register(u0);
static float patchB[32];
float Sad(float2 c, float2 v, float2 inv) {
  float s = 0; int n = 0;
  [unroll] for (int y = -4; y < 4; y++) [unroll] for (int x = -4; x < 4; x++) if (((x + y) & 1) == 0) {
    s += abs(LumaA.SampleLevel(Lin, (c + float2(x, y) + 0.5 - v) * inv, 0) - patchB[n]); n++;
  }
  return s / 32;
}
[numthreads(8,8,1)] void CSFlow(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float2 c = id.xy * 4.0 + 2.0, inv = 1.0 / lvl;
  int n = 0;
  [unroll] for (int y = -4; y < 4; y++) [unroll] for (int x = -4; x < 4; x++) if (((x + y) & 1) == 0) {
    patchB[n] = LumaB.SampleLevel(Lin, (c + float2(x, y) + 0.5) * inv, 0); n++;
  }
  float2 best = 0, pred = 0; float bestC = 1e9;
  if (cgrid.x == 0) { // niveau le plus grossier : recherche exhaustive
    [loop] for (int i = 0; i < 81; i++) {
      float2 v = float2(int(uint(i) % 9) - 4, int(uint(i) / 9) - 4); float k = Sad(c, v, inv) + 0.0015 * length(v);
      if (k < bestC) { bestC = k; best = v; }
    }
  } else {
    int2 cc = int2(id.xy / 2), hi = int2(cgrid) - 1;
    pred = FlowIn.Load(int3(clamp(cc, 0, hi), 0)).xy * 2;
    [loop] for (int i = 0; i < 10; i++) { // 9 voisins du niveau grossier + immobile (interface du jeu)
      float2 v = i == 9 ? float2(0, 0) : FlowIn.Load(int3(clamp(cc + int2(int(uint(i) % 3) - 1, int(uint(i) / 3) - 1), 0, hi), 0)).xy * 2;
      float k = Sad(c, v, inv) + 0.0012 * min(length(v - pred), 8);
      if (k < bestC) { bestC = k; best = v; }
    }
  }
  float st = 1; // affinage 1 px -> 1/2 -> 1/4 -> 1/8
  [loop] for (int r = 0; r < 4; r++) {
    float2 o = best;
    [loop] for (int j = 0; j < 9; j++) if (j != 4) {
      float2 v = o + float2(int(uint(j) % 3) - 1, int(uint(j) / 3) - 1) * st; float k = Sad(c, v, inv) + 0.0012 * min(length(v - pred), 8);
      if (k < bestC) { bestC = k; best = v; }
    }
    st *= 0.5;
  }
  FlowOut[id.xy] = float4(best, bestC, 0);
}
// Mediane vectorielle 3x3 : supprime les vecteurs aberrants sans flouter les contours.
[numthreads(8,8,1)] void CSMedian(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float4 f[9]; int i, j;
  [unroll] for (i = 0; i < 9; i++) f[i] = FlowIn.Load(int3(clamp(int2(id.xy) + int2(int(uint(i) % 3) - 1, int(uint(i) / 3) - 1), 0, int2(grid) - 1), 0));
  float best = 1e9; float4 o = f[4];
  [unroll] for (i = 0; i < 9; i++) {
    float s = i == 4 ? -1.0 : 0.0;
    [unroll] for (j = 0; j < 9; j++) s += min(length(f[i].xy - f[j].xy), 6);
    if (s < best) { best = s; o = f[i]; }
  }
  FlowOut[id.xy] = o;
}
// Mouvement dominant (camera) + erreur moyenne (detection de changement de scene).
[numthreads(1,1,1)] void CSGlobal() {
  float2 v[64]; float err = 0; int i, j;
  [loop] for (i = 0; i < 64; i++) { float4 f = FlowIn.Load(int3((uint2(i % 8, i / 8) * 2 + 1) * grid / 16, 0)); v[i] = f.xy; err += f.z; }
  float best = 1e9; float2 g = 0;
  [loop] for (i = 0; i < 64; i++) { float s = 0; [loop] for (j = 0; j < 64; j++) s += min(length(v[i] - v[j]), 8); if (s < best) { best = s; g = v[i]; } }
  FlowOut[uint2(0, 0)] = float4(g, err / 64, 0);
}

// ---------- Projection des vecteurs a l'instant t ----------
Texture2D<float4> Global : register(t3);
RWTexture2D<uint> SplatOut : register(u1);
// Ce qui bouge differemment de la camera (personnage, interface) passe devant le decor.
float Front(float2 v, float2 g) { return min(length(v - g), 6) / 6; }
[numthreads(8,8,1)] void CSSplat(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float4 f = FlowIn.Load(int3(id.xy, 0)); float2 g = Global.Load(int3(0, 0, 0)).xy;
  uint pr = uint(saturate(f.z * 5 + 0.15 - 0.15 * Front(f.xy, g)) * 4094);
  uint key = (pr << 20) | (id.y * grid.x + id.x);
  float2 p = float2(id.xy) + (t - 1) * f.xy * 0.25, b = floor(p), w = p - b;
  [unroll] for (int k = 0; k < 4; k++) {
    int2 o = int2(k & 1, k >> 1); float2 q = o ? w : 1 - w; int2 d = int2(b) + o;
    if (q.x * q.y > 0.12 && all(d >= 0) && all(d < int2(grid))) { uint old; InterlockedMin(SplatOut[uint2(d)], key, old); }
  }
}
// ---------- Choix du meilleur vecteur par zone, a l'instant t ----------
Texture2D<uint> Splat : register(t4);
float MatchT(float2 pos, float2 v) {
  float2 inv = 1.0 / l0; float s = 0;
  [unroll] for (int i = 0; i < 9; i++) {
    float2 q = pos + float2(int(uint(i) % 3) - 1, int(uint(i) / 3) - 1) * 1.5;
    s += abs(LumaA.SampleLevel(Lin, (q - t * v) * inv, 0) - LumaB.SampleLevel(Lin, (q + (1 - t) * v) * inv, 0));
  }
  return s / 9;
}
[numthreads(8,8,1)] void CSRefine(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= mid)) return;
  float2 pos = (id.xy + 0.5) * 2, g = Global.Load(int3(0, 0, 0)).xy, cp = pos / 4; int2 cell = int2(cp);
  float2 best = 0; float bestC = 1e9, bestE = 1;
  [loop] for (int i = 0; i < 11; i++) {
    float2 v; float pen;
    if (i < 9) {
      int2 q = cell + int2(int(uint(i) % 3) - 1, int(uint(i) / 3) - 1);
      if (any(q < 0) || any(q >= int2(grid))) continue;
      uint k = Splat.Load(int3(q, 0)); if (k == 0xFFFFFFFF) continue;
      k &= 0xFFFFF; v = FlowIn.Load(int3(k % grid.x, k / grid.x, 0)).xy; pen = 0.004 * length(q + 0.5 - cp);
    } else if (i == 9) { v = 0; pen = 0.012; } else { v = g; pen = 0.010; }
    float e = MatchT(pos, v), k2 = e + pen - 0.006 * Front(v, g);
    if (k2 < bestC) { bestC = k2; best = v; bestE = e; }
  }
  FlowOut[id.xy] = float4(best, bestE, 0);
}

// ---------- Rendu final pleine resolution ----------
Texture2D<float4> ColA : register(t0);
Texture2D<float4> ColB : register(t1);
Texture2D<float4> MidFlow : register(t2);
Texture2D<float4> Osd : register(t5);
void VSFull(uint i : SV_VertexID, out float4 pos : SV_Position, out float2 uv : TEXCOORD0) {
  uv = float2((i << 1) & 2, i & 2); pos = float4(uv * float2(2, -2) + float2(-1, 1), 0, 1);
}
bool Out(float2 u) { return any(u < 0) || any(u > 1); }
float3 Generate(float2 uv) {
  float4 g = Global.Load(int3(0, 0, 0));
  float2 mp = uv * mid - 0.5, b = floor(mp), f = mp - b;
  float3 acc = 0; float W = 0;
  [unroll] for (int k = 0; k < 4; k++) {
    int2 o = int2(k & 1, k >> 1); float2 q = o ? f : 1 - f;
    float2 v = MidFlow.Load(int3(clamp(int2(b) + o, 0, int2(mid) - 1), 0)).xy / l0;
    float2 ua = uv - t * v, ub = uv + (1 - t) * v;
    float3 a = ColA.SampleLevel(Lin, ua, 0).rgb, c = ColB.SampleLevel(Lin, ub, 0).rgb;
    float e = dot(abs(a - c), 0.3333), wb = saturate(t);
    wb = lerp(wb, wb < 0.5 ? 0.0 : 1.0, saturate(e * 5));
    if (Out(ub) && !Out(ua)) wb = 0; else if (Out(ua) && !Out(ub)) wb = 1;
    float w = (q.x * q.y + 0.02) * exp2(-e * 24) + 1e-5;
    acc += lerp(a, c, wb) * w; W += w;
  }
  // Interface fixe (texte, viseur, mini-carte) pendant que la camera bouge : la garder nette et immobile.
  if (dot(g.xy, g.xy) > 1) {
    float2 px = 1.0 / fullSize; float e0 = 0; float3 lo = 1, hi = 0, c0 = ColB.SampleLevel(Lin, uv, 0).rgb;
    [unroll] for (int i = 0; i < 9; i++) { // croix de rayon 1 puis 4 px : l'egalite se juge de pres, la presence de texte de plus loin
      int j = i > 4 ? i - 4 : i; float2 of = float2((j == 1) - (j == 2), (j == 3) - (j == 4)) * (i > 4 ? 4 : 1);
      float3 x = ColA.SampleLevel(Lin, uv + of * px, 0).rgb, y = ColB.SampleLevel(Lin, uv + of * px, 0).rgb;
      if (i < 5) e0 = max(e0, dot(abs(x - y), 0.3333)); lo = min(lo, y); hi = max(hi, y);
    }
    float w0 = 12 * smoothstep(0.05, 0.2, dot(hi - lo, 0.3333)) * saturate(1 - e0 * 70);
    acc += c0 * w0; W += w0;
  }
  acc /= W;
  if (g.z > 0.10) acc = t < 0.5 ? ColA.SampleLevel(Lin, uv, 0).rgb : ColB.SampleLevel(Lin, uv, 0).rgb; // changement de scene : pas d'image inventee
  return acc;
}
float4 PSFinal(float4 sp : SV_Position, float2 uv : TEXCOORD0) : SV_Target {
  float3 c; if (flags & 1) c = ColB.SampleLevel(Lin, uv, 0).rgb; else c = Generate(uv);
  if ((flags & 2) && all(uv >= osd.xy) && all(uv < osd.zw)) { float4 o = Osd.SampleLevel(Lin, (uv - osd.xy) / (osd.zw - osd.xy), 0); c = lerp(c * 0.45, o.rgb, o.r); }
  return float4(c, 1);
}

// ---------- Detection d'image en double ----------
[numthreads(8,8,1)] void CSDiff(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= lvl)) return;
  uint d = uint(abs(LumaA.Load(int3(id.xy, 0)) - LumaB.Load(int3(id.xy, 0))) * 65535), old; InterlockedMax(SplatOut[uint2(0, 0)], d, old);
}
