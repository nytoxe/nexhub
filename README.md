# NexHub — YOUR GAMING WORLD. ONE HUB.

> IA : lis `AGENTS.md` avant toute modification.

> Le dossier `nvidia-bridge/` contient une deuxième application, séparée : voir `nvidia-bridge/README.md`.

## Lancer (Windows, Node 20+)
    npm install
    npm run dev      # développement
    npm run dist     # installateur NSIS dans /release

## Architecture
- `electron/` : processus principal (IPC validé, lancement, scanners Steam/Epic, stockage). contextIsolation ON, nodeIntegration OFF, sandbox ON, preload minimal.
- `src/` : interface React (aucun accès Node). Pages dans `src/pages`.
- Connecteurs : un par plateforme dans `scanner.ts` (à scinder en dossier `connectors/` pour GOG, EA, Ubisoft, Battle.net).
- Stockage : JSON local (`userData/nexhub-data.json`) derrière `store.ts`. Remplaçable par SQLite (better-sqlite3 nécessite un rebuild natif, reporté).
- Social : Friends / Find Players en DONNÉES DE DÉMO, à brancher sur Supabase.

## Fonctionnel / non fonctionnel
OK : détection Steam (appmanifest) et Epic (manifests), ajout manuel .exe, PLAY (steam://, URI Epic, exe), favoris, recherche, retrait sans désinstallation, réglages.
Limites : pas de pochettes (couleur générée), temps de jeu seulement pour les .exe lancés par NexHub, pas de détection des jeux en cours via URI, messagerie/communautés/tournois/stats/IA/paiements non développés.

## v0.2.0 — Booster, Compte, Paramètres, Profils de jeu, Dashboard
- `electron/booster/` : `guard.ts` (protection : liste blanche d'actions, processus protégés, chemins Temp), `system.ts` (lecture système), `actions.ts` (seules opérations qui modifient), `modes.ts` (4 modes : analyse réelle -> plan -> validation -> historique restaurable).
- `electron/account.ts` : auth via API REST Supabase (votre projet requis). `electron/gamewatch.ts` : détection de jeu + rapport de session.
- Tests : `npm test` (garde-fous, plans par mode, parsing).
- Windows uniquement pour le Booster. Données indisponibles (température CPU, FPS, GPU non-NVIDIA) = affichées « indisponible », jamais inventées.
- Non implémenté : liste des appareils connectés, suppression du compte en ligne (fonction serveur requise), messagerie, communautés, tournois, découverte, IA, paiements, vrai backend social.

## Frame Gen — génération d'images x2 à x6
Page **PC > Frame Gen**. Moteur séparé `native/framegen/bin/nexhub-framegen.exe` (Windows 10 1903+, DirectX 11), le même sur AMD, NVIDIA et Intel.
- Fonctionnement : capture de la fenêtre (Windows Graphics Capture, rien n'est injecté dans le jeu) → estimation du mouvement sur la carte graphique → affichage dans une fenêtre superposée, transparente aux clics.
- `Zéro attente` : la vraie image part tout de suite, les suivantes sont prédites. `Image plus propre` : interpolation, délai de (n-1)/n image. Dans les deux cas, le délai du moteur est mesuré en direct, et la capture puis l'affichage par Windows ajoutent environ un rafraîchissement d'écran (estimation, non mesurée).
- Limites : jeu en fenêtré sans bordure, pas de HDR, jamais plus d'images que n'en affiche l'écran, défauts possibles autour des objets rapides, pas de mise à l'échelle (upscaling).
- Tests : `nexhub-framegen.exe --selftest` (qualité), `--pacingtest` (cadence), `--bench` (temps de calcul), `node native/framegen/test-e2e.mjs` (bout en bout, lancé par GitHub Actions).
- Compiler : `native/framegen/build.sh` (MinGW-w64).

## Publication sur GitHub et mises à jour automatiques
Tout passe par GitHub Actions : aucun token à créer, aucun pseudo à écrire dans le code (le dépôt est détecté automatiquement au moment de la publication).

**Première fois** : double-clic sur `Publier-sur-GitHub.bat`. Il installe Git et GitHub CLI si besoin, te connecte à GitHub dans le navigateur, crée le dépôt public `nexhub`, envoie le code et lance la première release. Après 5-10 min, télécharge `NexHub-Setup-x.y.z.exe` dans l'onglet *Releases* et installe-le.

**Chaque mise à jour** : double-clic sur `Installer-NexHub.bat`. Il installe les dépendances, lance les tests, publie automatiquement la nouvelle version sur GitHub (si tu as modifié quelque chose), puis installe NexHub sur ton PC. Sans modification, il n'y a rien à publier et il réinstalle simplement. Pour publier sans réinstaller : `Publier-Mise-a-jour.bat` (ou `npm run maj`). Il lance les tests, passe à la version suivante (0.2.0 → 0.2.1), pousse sur GitHub ; GitHub construit et publie l'installateur. Les apps installées la proposent au démarrage, toutes les 4 h ou via le bouton.

À savoir :
- Le dépôt doit rester **public** (sinon les apps ne peuvent pas lire les releases).
- Les mises à jour ne fonctionnent que dans l'app installée (pas avec `npm run dev`). Un installateur fait en local est relié automatiquement à ton dépôt (`scripts/set-publish.js`).
- Pas de signature de code : Windows SmartScreen peut avertir (« Informations complémentaires » → « Exécuter quand même »).
- Si la release échoue : onglet *Actions* du dépôt, ouvrir le run en rouge.
