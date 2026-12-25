// FrameBoost — shaders (Direct3D 11, cs_5_0 / ps_5_0). Meme code sur AMD, NVIDIA et Intel.
// v = mouvement de A (image precedente) vers B (derniere). t = instant genere : 0 = A, 1 = B ; t<1 interpolation, t>1 prediction.
// Champ « B » : vecteurs ranges a la position dans B (A(x-v) ~ B(x)). Champ « A » : ranges a la position dans A (B(x+v) ~ A(x)).
cbuffer C : register(b0) {
  uint2 l0;     // taille de l'image de travail (niveau 0)
  uint2 lvl;    // taille du niveau en cours
  uint2 grid;   // grille de vecteurs du niveau en cours (1 vecteur / 4x4 px)
  uint2 cgrid;  // grille du niveau plus grossier (0 = aucun)
  uint2 mid;    // grille affinee (l0 / 2)
  float t;
  uint flags;   // 1 = copie directe de B, 2 = afficher le compteur
  float4 osd;   // rectangle du compteur (uv : x0, y0, x1, y1)
  float2 fullSize;
  float dir;    // +1 : champ B, -1 : champ A
  float pad;
  float4 crop;  // decoupe de l'image capturee (uv : x0, y0, largeur, hauteur)
};
SamplerState Lin : register(s0);
float Dist(float3 a, float3 b) { return dot(abs(a - b), float3(0.35, 0.40, 0.25)); }

// ---------- Images reduites (couleur : rouge et vert de meme luminosite restent distincts) ----------
Texture2D<float4> ColorIn : register(t0);
RWTexture2D<unorm float4> SmallOut : register(u0);
[numthreads(8,8,1)] void CSDown(uint3 id : SV_DispatchThreadID) { // lvl = taille de sortie
  if (any(id.xy >= lvl)) return;
  float2 p = 1.0 / lvl, uv = (id.xy + 0.5) * p, o = p * 0.25;
  SmallOut[id.xy] = 0.25 * (ColorIn.SampleLevel(Lin, uv + float2(-o.x, -o.y), 0) + ColorIn.SampleLevel(Lin, uv + float2(o.x, -o.y), 0)
                          + ColorIn.SampleLevel(Lin, uv + float2(-o.x, o.y), 0) + ColorIn.SampleLevel(Lin, uv + float2(o.x, o.y), 0));
}

// ---------- Flux optique grossier -> fin (blocs 8x8, sous-pixel) ----------
// P = image de reference (celle ou le champ est range), Q = l'autre. dir * v = decalage a retirer pour lire Q.
Texture2D<float4> Q : register(t0);
Texture2D<float4> P : register(t1);
Texture2D<float4> FlowIn : register(t2);
Texture2D<float4> Cell : register(t3);     // couleur moyenne de chaque cellule 4x4 de P
Texture2D<float4> PrevFlow : register(t4); // champ de la paire d'images precedente (mouvement regulier)
RWTexture2D<float4> FlowOut : register(u0);
static float3 patchP[32];
void LoadPatch(float2 c, float2 inv) {
  int n = 0; [unroll] for (int y = -4; y < 4; y++) [unroll] for (int x = -4; x < 4; x++) if (((x + y) & 1) == 0) { patchP[n] = P.SampleLevel(Lin, (c + float2(x, y) + 0.5) * inv, 0).rgb; n++; }
}
float Sad(float2 c, float2 v, float2 inv) {
  float s = 0; int n = 0; float2 o = c + 0.5 - dir * v;
  [unroll] for (int y = -4; y < 4; y++) [unroll] for (int x = -4; x < 4; x++) if (((x + y) & 1) == 0) { float2 u = (o + float2(x, y)) * inv; s += any(u != saturate(u)) ? 0.05 : min(Dist(Q.SampleLevel(Lin, u, 0).rgb, patchP[n]), 0.25); n++; } // hors ecran : cout neutre, le voisinage decide
  return s / 32;
}
[numthreads(8,8,1)] void CSFlow(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float2 c = id.xy * 4.0 + 2.0, inv = 1.0 / lvl; LoadPatch(c, inv);
  // Une seule boucle : d'abord les candidats, puis l'affinage 1 px -> 1/2 -> 1/4 -> 1/8 autour du meilleur.
  bool top = cgrid.x == 0; uint nc = top ? 81 : 11; int2 cc = int2(id.xy / 2), hi = int2(max(cgrid, 1)) - 1;
  float2 best = 0, pred = 0, o = 0; float bestC = 1e9, bestD = 0, st = 2; if (!top) pred = FlowIn.Load(int3(clamp(cc, 0, hi), 0)).xy * 2;
  [loop] for (uint i = 0; i < nc + 16; i++) {
    float2 v = 0;
    if (i >= nc) { uint r = (i - nc) & 3; if (r == 0) { o = best; st *= 0.5; } v = best + (r < 2 ? float2(r ? 1 : -1, 0) : float2(0, r == 2 ? 1 : -1)) * st; }
    else if (top) v = float2(int(i % 9) - 4, int(i / 9) - 4);
    else if (i < 9) v = FlowIn.Load(int3(clamp(cc + int2(int(i % 3) - 1, int(i / 3) - 1), 0, hi), 0)).xy * 2; // voisins du niveau grossier
    else if (i == 10) v = PrevFlow.Load(int3(id.xy, 0)).xy;                                                   // mouvement precedent (9 = immobile)
    float d = Sad(c, v, inv), k = d + 0.0015 * min(length(v - pred), 6); if (k < bestC) { bestC = k; bestD = d; best = v; }
  }
  FlowOut[id.xy] = float4(best, bestD, 0);
}
// Propagation : chaque cellule reprend le vecteur d'une voisine s'il explique aussi bien l'image et s'accorde mieux au voisinage
// de meme couleur. C'est ce qui garde une surface unie (carrosserie, mur, ciel) d'un seul bloc.
[numthreads(8,8,1)] void CSProp(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float2 c = id.xy * 4.0 + 2.0, inv = 1.0 / lvl; LoadPatch(c, inv); int2 hi = int2(grid) - 1; int step = max(1, int(pad));
  float4 f[9]; float w[9]; float W = 0; float3 me = Cell.Load(int3(min(id.xy, grid - 1), 0)).rgb; uint i, j;
  [unroll] for (i = 0; i < 9; i++) { int2 q = clamp(int2(id.xy) + int2(int(i % 3) - 1, int(i / 3) - 1) * step, 0, hi); f[i] = FlowIn.Load(int3(q, 0)); w[i] = i == 4 ? 0 : 0.08 + exp2(-Dist(me, Cell.Load(int3(q, 0)).rgb) * 40); W += w[i]; }
  float best = 1e9; float4 o = f[4];
  [loop] for (i = 0; i < 9; i++) {
    float d = i == 4 ? f[4].z : Sad(c, f[i].xy, inv), s = 0; [unroll] for (j = 0; j < 9; j++) s += w[j] * min(length(f[i].xy - f[j].xy), 4);
    float k = d + 0.024 * s / W; if (k < best) { best = k; o = float4(f[i].xy, d, 0); }
  }
  FlowOut[id.xy] = o;
}
// Mouvement dominant (camera) + erreur moyenne (changement de scene).
[numthreads(1,1,1)] void CSGlobal() {
  float2 v[64]; float err = 0; uint i, j;
  [loop] for (i = 0; i < 64; i++) { float4 f = FlowIn.Load(int3((uint2(i % 8, i / 8) * 2 + 1) * grid / 16, 0)); v[i] = f.xy; err += f.z; }
  float best = 1e9; float2 g = 0;
  [loop] for (i = 0; i < 64; i++) { float s = 0; [loop] for (j = 0; j < 64; j++) s += min(length(v[i] - v[j]), 8); if (s < best) { best = s; g = v[i]; } }
  FlowOut[uint2(0, 0)] = float4(g, err / 64, 0);
}
// Coherence aller-retour : w = 1 si la zone n'existe que dans une des deux images (cachee ou decouverte).
Texture2D<float4> OtherFlow : register(t3);
[numthreads(8,8,1)] void CSOcc(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float4 f = FlowIn.Load(int3(id.xy, 0)); float2 p = float2(id.xy) - dir * f.xy / 4; int2 b = int2(floor(p)); float m = 1e9;
  [unroll] for (uint k = 0; k < 4; k++) m = min(m, length(OtherFlow.Load(int3(clamp(b + int2(k & 1, k >> 1), 0, int2(grid) - 1), 0)).xy - f.xy));
  bool off = any(p < -0.5) || any(p > float2(grid) - 0.5); f.w = off ? 1 : saturate((m - 1.5 - 0.05 * length(f.xy)) / 2); FlowOut[id.xy] = f;
}

// ---------- Projection des vecteurs a l'instant t ----------
Texture2D<float4> Global : register(t3);
RWTexture2D<uint> SplatOut : register(u1);
// Ce qui bouge differemment de la camera (personnage, interface) passe devant le decor.
float Front(float2 v, float2 g) { return min(length(v - g), 6) / 6; }
[numthreads(8,8,1)] void CSSplat(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= grid)) return;
  float4 f = FlowIn.Load(int3(id.xy, 0)); float2 g = Global.Load(int3(0, 0, 0)).xy;
  uint pr = uint(saturate(f.z * 4 + f.w * 0.3 + 0.1 - 0.1 * Front(f.xy, g)) * 4094), key = (pr << 20) | (id.y * grid.x + id.x);
  float2 p = float2(id.xy) + (dir > 0 ? t - 1 : t) * f.xy * 0.25, b = floor(p), w = p - b;
  [unroll] for (uint k = 0; k < 4; k++) {
    int2 o = int2(k & 1, k >> 1); float2 q = o ? w : 1 - w; int2 d = int2(b) + o;
    if (q.x * q.y > 0.12 && all(d >= 0) && all(d < int2(grid))) { uint old; InterlockedMin(SplatOut[uint2(d)], key, old); }
  }
}
// ---------- Choix du meilleur vecteur par zone, a l'instant t ----------
Texture2D<float4> SA : register(t0);
Texture2D<float4> SB : register(t1);
Texture2D<float4> FieldB : register(t2);
Texture2D<uint> SplatB : register(t4);
Texture2D<uint> SplatA : register(t5);
Texture2D<float4> FieldA : register(t6);
float MatchT(float2 pos, float2 v) {
  float2 inv = 1.0 / l0; float s = 0;
  [unroll] for (uint i = 0; i < 9; i++) { float2 q = pos + float2(int(i % 3) - 1, int(i / 3) - 1) * 1.5, ua = (q - t * v) * inv, ub = (q + (1 - t) * v) * inv;
    s += any(ua != saturate(ua)) || any(ub != saturate(ub)) ? 0.045 : min(Dist(SA.SampleLevel(Lin, ua, 0).rgb, SB.SampleLevel(Lin, ub, 0).rgb), 0.3); }
  return s / 9;
}
[numthreads(8,8,1)] void CSRefine(uint3 id : SV_DispatchThreadID) { // sortie : vecteur, cout, visibilite (0 = les deux, 1 = B seule, -1 = A seule)
  if (any(id.xy >= mid)) return;
  float2 pos = (id.xy + 0.5) * 2, g = Global.Load(int3(0, 0, 0)).xy, cp = pos / 4; int2 cell = int2(cp);
  float2 best = 0; float bestC = 1e9, vis = 0;
  [loop] for (uint i = 0; i < 20; i++) {
    float2 v; float pen, occ = 0; uint j = i % 9;
    if (i < 18) {
      if (j == 0 || j == 2 || j == 6 || j == 8) continue; // croix
      int2 q = cell + int2(int(j % 3) - 1, int(j / 3) - 1); if (any(q < 0) || any(q >= int2(grid))) continue;
      uint k; if (i < 9) k = SplatB.Load(int3(q, 0)); else k = SplatA.Load(int3(q, 0)); if (k == 0xFFFFFFFF) continue;
      k &= 0xFFFFF; float4 f; int3 a = int3(k % grid.x, k / grid.x, 0); if (i < 9) f = FieldB.Load(a); else f = FieldA.Load(a);
      v = f.xy; pen = 0.005 * length(q + 0.5 - cp); occ = f.w > 0.5 ? (i < 9 ? 1 : -1) : 0;
      if (occ < 0 && t > 1) continue;
    } else if (i == 18) { v = 0; pen = 0.012; } else { v = g; pen = 0.012; }
    float e = MatchT(pos, v); if (occ != 0) e = min(e, 0.045); float k2 = e + pen - 0.006 * Front(v, g);
    if (k2 < bestC) { bestC = k2; best = v; vis = occ; }
  }
  FlowOut[id.xy] = float4(best, bestC, vis);
}
// Vote du voisinage : supprime les vecteurs isoles qui dechirent les objets.
[numthreads(8,8,1)] void CSClean(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= mid)) return;
  float2 pos = (id.xy + 0.5) * 2; float4 f[9]; float w[9]; float W = 0; uint i, j; float3 me = SB.SampleLevel(Lin, (pos + (1 - t) * FieldB.Load(int3(id.xy, 0)).xy) / l0, 0).rgb;
  [unroll] for (i = 0; i < 9; i++) { int2 q = clamp(int2(id.xy) + int2(int(i % 3) - 1, int(i / 3) - 1), 0, int2(mid) - 1); f[i] = FieldB.Load(int3(q, 0)); w[i] = i == 4 ? 0 : 0.1 + exp2(-Dist(me, SB.SampleLevel(Lin, ((q + 0.5) * 2 + (1 - t) * f[i].xy) / l0, 0).rgb) * 30); W += w[i]; }
  float best = 1e9; float4 o = f[4];
  [loop] for (i = 0; i < 9; i++) {
    float e = MatchT(pos, f[i].xy), s = 0; if (f[i].w != 0) e = min(e, 0.045); [unroll] for (j = 0; j < 9; j++) s += w[j] * min(length(f[i].xy - f[j].xy), 4);
    float k = e + 0.03 * s / W; if (k < best) { best = k; o = f[i]; }
  }
  FlowOut[id.xy] = o;
}

// ---------- Rendu final pleine resolution ----------
Texture2D<float4> ColA : register(t0);
Texture2D<float4> ColB : register(t1);
Texture2D<float4> MidFlow : register(t2);
Texture2D<float4> Osd : register(t5);
void VSFull(uint i : SV_VertexID, out float4 pos : SV_Position, out float2 uv : TEXCOORD0) { uv = float2((i << 1) & 2, i & 2); pos = float4(uv * float2(2, -2) + float2(-1, 1), 0, 1); }
bool Out(float2 u) { return any(u < 0) || any(u > 1); }
// Lecture bicubique (Catmull-Rom, 9 lectures) : le deplacement d'une fraction de pixel ne floute plus l'image.
float3 Sharp(Texture2D<float4> T, float2 uv) {
  float2 sz = fullSize, p = uv * sz, c = floor(p - 0.5) + 0.5, f = p - c, w0 = f * (-0.5 + f * (1 - 0.5 * f)), w1 = 1 + f * f * (-2.5 + 1.5 * f), w2 = f * (0.5 + f * (2 - 1.5 * f)), w3 = f * f * (-0.5 + 0.5 * f), w12 = w1 + w2;
  float2 a = (c - 1) / sz, b = (c + w2 / w12) / sz, d = (c + 2) / sz; float3 r = 0, m = T.SampleLevel(Lin, float2(b.x, b.y), 0).rgb;
  r += T.SampleLevel(Lin, float2(b.x, a.y), 0).rgb * w12.x * w0.y + T.SampleLevel(Lin, float2(a.x, b.y), 0).rgb * w0.x * w12.y + m * w12.x * w12.y + T.SampleLevel(Lin, float2(d.x, b.y), 0).rgb * w3.x * w12.y + T.SampleLevel(Lin, float2(b.x, d.y), 0).rgb * w12.x * w3.y;
  return max(0, r / (w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y));
}
float3 Generate(float2 uv) {
  float4 g = Global.Load(int3(0, 0, 0)); float2 mp = uv * mid - 0.5, b = floor(mp), f = mp - b; float2 V = 0; float bestK = 1e9, vis = 0, E = 0;
  // Les quatre zones voisines bougent pareil (cas courant) : rien a departager, on evite six lectures sur huit.
  int2 hiM = int2(mid) - 1, bi = int2(b); float4 m0 = MidFlow.Load(int3(clamp(bi, 0, hiM), 0)), m1 = MidFlow.Load(int3(clamp(bi + int2(1, 0), 0, hiM), 0)), m2 = MidFlow.Load(int3(clamp(bi + int2(0, 1), 0, hiM), 0)), m3 = MidFlow.Load(int3(clamp(bi + 1, 0, hiM), 0));
  float4 same = abs(m1 - m0) + abs(m2 - m0) + abs(m3 - m0); bool one = max(same.x, same.y) < 0.02 && same.w == 0;
  [loop] for (uint k = 0; k < (one ? 1u : 4u); k++) { // un seul vecteur par pixel : melanger plusieurs mouvements cree le flou
    int2 o = int2(k & 1, k >> 1); float2 q = o ? f : 1 - f; float4 m = k == 0 ? m0 : k == 1 ? m1 : k == 2 ? m2 : m3; float2 v = m.xy / l0;
    float e = Out(uv - t * v) || Out(uv + (1 - t) * v) ? 0.05 : Dist(ColA.SampleLevel(Lin, uv - t * v, 0).rgb, ColB.SampleLevel(Lin, uv + (1 - t) * v, 0).rgb), s = (m.w != 0 ? min(e, 0.05) : e) + 0.03 * (1 - q.x * q.y);
    if (s < bestK) { bestK = s; V = v; vis = m.w; E = e; }
  }
  float2 ua = uv - t * V, ub = uv + (1 - t) * V; float wb = saturate(t); if (vis > 0.5) wb = 1; else if (vis < -0.5) wb = 0; else wb = lerp(wb, wb < 0.5 ? 0.0 : 1.0, saturate(E * 8));
  if (Out(ub) && !Out(ua)) wb = 0; else if (Out(ua) && !Out(ub)) wb = 1;
  float3 acc = 0; [branch] if (wb > 0.001) acc += Sharp(ColB, ub) * wb; [branch] if (wb < 0.999) acc += Sharp(ColA, ua) * (1 - wb);
  // Interface fixe (texte, viseur, mini-carte) : la garder nette et immobile quand le decor bouge derriere.
  // Reperage : au moins trois points voisins immobiles ET de couleurs contrastees (lettre + contour), alors que la zone est censee bouger.
  [branch] if (dot(V * l0, V * l0) > 0.5) {
    float2 px = 1.0 / fullSize; float3 lo = 1, hi = 0, c0 = ColB.SampleLevel(Lin, uv, 0).rgb; float n = 0, s0 = Dist(ColA.SampleLevel(Lin, uv, 0).rgb, c0);
    [branch] if (s0 < 0.03) {
      [unroll] for (uint i = 0; i < 13; i++) { uint j = i > 0 ? (i - 1) % 4 : 0; float rad = i > 8 ? 4 : i > 4 ? 2 : 1; float2 of = i == 0 ? float2(0, 0) : float2(int(j == 0) - int(j == 1), int(j == 2) - int(j == 3)) * rad;
        float3 x = ColA.SampleLevel(Lin, uv + of * px, 0).rgb, y = ColB.SampleLevel(Lin, uv + of * px, 0).rgb; if (Dist(x, y) < 0.02) { n++; lo = min(lo, y); hi = max(hi, y); } }
      float w = saturate((n - 3) / 3) * smoothstep(0.12, 0.3, dot(hi - lo, 0.3333)) * saturate(3 - s0 * 100); acc = lerp(acc, c0, w);
    }
  }
  if (g.z > 0.12) { if (t < 0.5) acc = ColA.SampleLevel(Lin, uv, 0).rgb; else acc = ColB.SampleLevel(Lin, uv, 0).rgb; } // changement de scene : pas d'image inventee
  return acc;
}
float4 PSFinal(float4 sp : SV_Position, float2 uv : TEXCOORD0) : SV_Target {
  float3 c; [branch] if (flags & 1) c = ColB.SampleLevel(Lin, uv, 0).rgb; else c = Generate(uv);
  if ((flags & 2) && all(uv >= osd.xy) && all(uv < osd.zw)) { float4 o = Osd.SampleLevel(Lin, (uv - osd.xy) / (osd.zw - osd.xy), 0); c = lerp(c * 0.45, o.rgb, o.r); }
  return float4(c, 1);
}
// Decoupe (et mise a l'echelle si besoin) de l'image capturee.
float4 PSCrop(float4 sp : SV_Position, float2 uv : TEXCOORD0) : SV_Target { return float4(ColA.SampleLevel(Lin, crop.xy + uv * crop.zw, 0).rgb, 1); }

// ---------- Detection d'image en double ----------
[numthreads(8,8,1)] void CSDiff(uint3 id : SV_DispatchThreadID) {
  if (any(id.xy >= lvl)) return;
  uint d = uint(Dist(Q.Load(int3(id.xy, 0)).rgb, P.Load(int3(id.xy, 0)).rgb) * 65535), old; InterlockedMax(SplatOut[uint2(0, 0)], d, old);
}
