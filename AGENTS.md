# AGENTS.md — Instructions pour les IA qui travaillent sur NexHub

Lis ce fichier en entier avant de modifier quoi que ce soit. L'utilisateur parle français et n'est pas développeur : réponds en français, simplement, et livre toujours un projet complet et prêt à l'emploi.

## 1. Règle de livraison (OBLIGATOIRE)

- Le projet circule sous forme de zip **numéroté** : `nexhub1.zip`, `nexhub2.zip`, `nexhub3.zip`…
- Quand tu reçois `nexhubN.zip`, tu livres **`nexhub{N+1}.zip`**. Ne livre jamais un zip sans numéro et ne réutilise jamais un numéro.
- Si le zip reçu n'a pas de numéro, prends le numéro de la ligne « Dernière livraison » ci-dessous et ajoute 1.
- Le zip contient un seul dossier racine `nexhub/`. Exclure : `node_modules/`, `dist/`, `dist-electron/`, `release/`, `.git/`.
- Avant de livrer : mets à jour la ligne ci-dessous, puis vérifie que `npm run build` et `npm test` passent.

**Dernière livraison : nexhub8.zip**

## 2. Le projet

Application de bureau **Windows** (Electron 33 + React 18 + Vite 5 + Tailwind 3 + TypeScript), interface en français.

- `electron/` : processus principal (Node). `main.ts` (fenêtre, jeux, lancement), `ipc.ts` (tous les autres canaux, via l'helper `h(...)`), `preload.ts` (pont vers l'interface), `updater.ts` (mises à jour), `store.ts` (données JSON dans `userData/nexhub-data.json` : `load()` / `save()`), `scanner.ts` (Steam/Epic), `account.ts` (Supabase), `gamewatch.ts`, `booster/` (optimisation PC), `framegen.ts` (pilote du moteur de génération d'images), `tests/`.
- `native/framegen/` : moteur de génération d'images (C++ / Direct3D 11), programme séparé `bin/nexhub-framegen.exe`, **compilé et versionné** (l'utilisateur n'a pas de compilateur), embarqué par `extraResources`.
- `nvidia-bridge/` : **application séparée** (C# / WPF, .NET 10), indépendante de NexHub : traduction DLSS vers FSR/XeSS sur carte AMD. Lire `nvidia-bridge/README.md`. Règles : ne jamais afficher « démontré » sans essai réussi, ne jamais livrer de fichier NVIDIA ou OptiScaler, ne jamais toucher un jeu sans passer par `FileTransaction`. **Ne pas publier ses installeurs en release GitHub** : la dernière release doit rester celle de NexHub, sinon ses mises à jour cassent. Exclure aussi du zip `nvidia-bridge/**/bin` et `obj` (sauf `native/probe/bin`), `publish/`, `release/`.
- `src/` : interface React, sans accès à Node. Pages dans `src/pages/`, navigation dans `src/App.tsx` (`GROUPS`), types partagés dans `src/types.ts`.
- `scripts/set-publish.js` : relie les mises à jour au dépôt GitHub (owner/repo).

Commandes : `npm run dev` (développement), `npm run build`, `npm test`, `npm run dist` (installateur local dans `release/`).

## 3. Règles de code

- **Sécurité Electron à ne jamais affaiblir** : `contextIsolation: true`, `nodeIntegration: false`, `sandbox: true`.
- **Nouveau canal IPC** : le déclarer dans `electron/ipc.ts` avec `h('domaine:action', ...)`, valider chaque argument (`isStr`, etc.), **et** l'ajouter à la liste blanche `CHANNELS` (ou `EVENTS` pour un événement) dans `electron/preload.ts`. Sinon l'interface reçoit « canal non autorisé ».
- **Booster** : toute action qui modifie le système passe par `electron/booster/actions.ts` et les garde-fous de `guard.ts`. Ne jamais inventer de données : afficher « indisponible ».
- **Frame Gen** : après toute modification de `native/framegen/src`, relancer `native/framegen/build.sh` (`--shaders` si `shaders.hlsl` change) et versionner l'exe. Vérifier `.github/workflows/framegen.yml` (tests sur un vrai Windows, sans carte graphique). Ne jamais injecter de code dans les jeux ; ne jamais promettre « aucun délai » : afficher les mesures.
- Textes visibles par l'utilisateur en français.
- Ne pas ajouter de module natif (nécessite un rebuild) sans le dire clairement.

## 4. Mises à jour et publication (ne pas casser)

- Pipeline : `Installer-NexHub.bat` → tests → `npm version patch` → `git push --follow-tags` → GitHub Actions (`.github/workflows/release.yml`) construit et publie la release → les apps installées se mettent à jour via `electron-updater`.
- **Ne modifie pas `version` dans `package.json` à la main** : les scripts `.bat` l'incrémentent. Le tag `vX.Y.Z` doit correspondre à cette version, sinon le workflow échoue.
- **Ne remplace pas `build.publish.owner` / `repo` à la main** : `scripts/set-publish.js` les remplit (depuis GitHub Actions ou le remote git).
- Garder `nsis.artifactName` sans espaces (`NexHub-Setup-${version}.${ext}`), sinon la détection des mises à jour casse.
- `electron-updater` doit rester dans `dependencies` (pas `devDependencies`).
- Le dépôt GitHub doit rester public.

Fichiers `.bat` : fins de ligne **CRLF**, texte sans accents dans les `echo` (console Windows), `%%` dans les boucles `for`.

## 5. État actuel

Fonctionnel : Frame Gen (x2 à x6, jamais testé par l'IA sur une vraie carte AMD/NVIDIA), détection Steam/Epic, ajout manuel `.exe`, lancement, favoris, Booster (4 modes, historique restaurable), profils de jeu, tableau de bord PC, compte Supabase, paramètres, mises à jour automatiques.
Non fait / démo : Friends et Find Players (données de démo), messagerie, communautés, tournois, store, IA, paiements. Voir `README.md`.
