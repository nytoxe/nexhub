// Cadence des images : quand afficher quoi. Logique pure (testee sans carte graphique).
#pragma once
#include <algorithm>
#include <cmath>
#include <deque>
#include <vector>
struct Slot { double due; float t; };
/** Low : la vraie image part tout de suite, tout le reste est predit. Mix : moitie predit, l'attente est divisee par deux environ (x3 et plus). Max : rien n'est predit. */
enum class Mode { Low, Mix, Max };
class Pacer {
  std::deque<double> dts; double last = -1;
public:
  Mode mode = Mode::Mix; int mult = 2; double refreshHz = 60; int effective = 1; double interval = 0;
  void reset() { last = -1; dts.clear(); interval = 0; effective = 1; }
  static int ahead(Mode m, int n) { return m == Mode::Low ? n - 1 : m == Mode::Mix ? (n - 1) / 2 : 0; } // images predites au-dela de la derniere vraie
  /** Nouvelle image du jeu (stamp : son heure d'affichage, now : maintenant, en ms). Renvoie les images a produire. */
  std::vector<Slot> onFrame(double stamp, double now) {
    std::vector<Slot> s; double dt = last < 0 ? 0 : stamp - last; last = stamp;
    if (dt <= 0.5 || dt > 250) { if (dt > 250) { dts.clear(); interval = 0; } effective = 1; s.push_back({ now, 1.0f }); return s; }
    dts.push_back(dt); if (dts.size() > 9) dts.pop_front();
    std::vector<double> v(dts.begin(), dts.end()); std::nth_element(v.begin(), v.begin() + v.size() / 2, v.end()); interval = v[v.size() / 2];
    int cap = std::max(1, (int)std::floor(interval * refreshHz / 1000 + 0.3)), n = effective = std::clamp(mult, 1, cap); // inutile de calculer plus d'images que l'ecran n'en affiche
    int e = ahead(mode, n); double step = interval / n;
    // Windows arrondit l'heure des images au rafraichissement : un petit ecart n'est pas un vrai changement de vitesse, le corriger ferait trembler l'image.
    double real = std::abs(dt - interval) < std::max(0.3 * interval, 1200 / refreshHz) ? interval : dt;
    for (int i = 0; i < n; i++) { double t = (double)(i + 1 + e) / n; if (i + 1 + e == n) t = 1; else if (t > 1) t = 1 + std::min(1.0, (t - 1) * interval / real); s.push_back({ now + i * step, (float)t }); }
    return s;
  }
};
