// Cadence des images : quand afficher quoi. Logique pure (testee sans carte graphique).
#pragma once
#include <algorithm>
#include <cmath>
#include <deque>
#include <vector>
struct Slot { double due; float t; };
class Pacer {
  std::deque<double> dts; double last = -1;
public:
  bool lowLatency = true; int mult = 2; double refreshHz = 60; int effective = 1; double interval = 0;
  void reset() { last = -1; dts.clear(); interval = 0; effective = 1; }
  /** Nouvelle image du jeu (stamp : son heure d'affichage, now : maintenant, en ms). Renvoie les images a produire. */
  std::vector<Slot> onFrame(double stamp, double now) {
    std::vector<Slot> s; double dt = last < 0 ? 0 : stamp - last; last = stamp;
    if (dt <= 0.5 || dt > 250) { if (dt > 250) { dts.clear(); interval = 0; } effective = 1; s.push_back({ now, 1.0f }); return s; }
    dts.push_back(dt); if (dts.size() > 9) dts.pop_front();
    std::vector<double> v(dts.begin(), dts.end()); std::nth_element(v.begin(), v.begin() + v.size() / 2, v.end()); interval = v[v.size() / 2];
    int cap = std::max(1, (int)std::floor(interval * refreshHz / 1000 + 0.3)); int n = effective = std::clamp(mult, 1, cap); // inutile de calculer plus d'images que l'ecran n'en affiche
    double step = interval / n;
    if (lowLatency) { // la vraie image part tout de suite, les suivantes sont predites
      s.push_back({ now, 1.0f }); for (int k = 1; k < n; k++) s.push_back({ now + k * step, (float)(1 + std::min(1.0, k * step / dt)) });
    } else for (int k = 1; k <= n; k++) s.push_back({ now + (k - 1) * step, k == n ? 1.0f : (float)k / n }); // la vraie image attend (n-1)/n intervalle
    return s;
  }
};
