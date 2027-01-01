# J.A.R.V.I.S pour Windows

Assistant personnel vocal pour Windows 10 et 11 (64 bits). C'est la version ordinateur de l'application Android du dossier `jarvis-android/`. Electron, React et TypeScript, avec un petit programme d'aide en C++.

## Installer

Lancer `JARVIS-Setup-x.y.z.exe`. L'installateur n'est pas signé : Windows affiche « Windows a protégé votre ordinateur ». Cliquer sur **Informations complémentaires**, puis **Exécuter quand même**.

Ensuite, dans **Paramètres**, coller sa clé (OpenRouter par défaut) et cliquer sur **Tester**.

La voix neuronale est à part, pour alléger le téléchargement : lancer `JARVIS-Voix-x.y.z.exe` après l'installation. Sans elle, JARVIS parle avec la voix de Windows.

## Ce qu'il fait

- **Écoute** : « Jarvis » est reconnu sur l'ordinateur, en permanence, même fenêtre fermée. Il attend 2 secondes de silence avant de répondre (réglable).
- **Animation** : « Je vous écoute » et le texte en direct, en bas de l'écran, par-dessus les autres applications.
- **Ordinateur** : applications et jeux (menu Démarrer, Steam, Epic), fenêtres, volume, musique, luminosité, captures, presse-papiers, verrouillage, veille, extinction, état du PC.
- **Organisation** : minuteurs, rappels, tâches, mémoire personnelle, historique.
- **Fichiers** : recherche, ouverture, lecture de textes, notes. Jamais de suppression ni de remplacement.
- **Internet** : recherche, pages web, météo, brouillons d'e-mail.
- **Discord** : par un bot de l'utilisateur et les API officielles.

Les actions importantes (extinction, corbeille, message Discord, lancement d'un programme) demandent une confirmation.

## Limites connues

- L'animation ne peut pas s'afficher sur un jeu en **plein écran exclusif** : choisir « fenêtré sans bordure ». La voix fonctionne quand même.
- Avec un **casque Bluetooth**, utiliser son micro fait baisser la qualité du son sous Windows. Choisir un autre micro dans Paramètres, Écoute.
- JARVIS doit être lancé et l'ordinateur allumé pour entendre et pour les rappels. Un rappel manqué est signalé au retour.
- Discord : le bot peut apparaître dans un salon vocal, mais **il n'émet et n'écoute aucun son** (le chiffrement vocal de Discord n'est pas implémenté).
- Pas d'accès à l'agenda Windows ni aux e-mails reçus.

## Données

Tout est dans `%APPDATA%\JARVIS`. Les clés sont chiffrées par Windows (DPAPI) et ne sont jamais écrites dans les journaux. Seul le texte des demandes part chez le fournisseur d'IA choisi, jamais le son.

## Compiler

```
npm install
npm start                 # lancer l'application
native/build.sh           # refaire bin/jarvis-helper.exe (MinGW)
npm run dist              # fabriquer l'installateur dans release/ (makensis)
```

Les modèles vocaux ne sont pas dans le dépôt : ils viennent de `jarvis-android/app/src/main/assets`, ou du dossier indiqué par `JARVIS_MODELS`. Pour `npm start`, les placer (ou créer un lien) dans `models/`.

## Composants

Electron et Chromium ; sherpa-onnx (Apache 2.0) ; modèle français Kroko et voix Supertonic, sous leurs licences respectives ; polices Orbitron et Rajdhani (OFL) ; icônes Material Symbols (Apache 2.0).
