# NVIDIA Bridge

Application Windows qui permet d'utiliser, sur une carte AMD, des réglages de jeu prévus pour NVIDIA. Cible principale : **Radeon 780M**.

Le jeu demande du DLSS. Un moteur de traduction (OptiScaler) reçoit la demande et la fait calculer par FSR ou XeSS. Le DLSS de NVIDIA lui-même ne tourne pas sur une carte AMD, et l'application ne prétend jamais le contraire.

L'étude complète est dans [`docs/FAISABILITE-780M.md`](docs/FAISABILITE-780M.md).

## Ce qui marche, ce qui ne marche pas

| Fonction | Sur une 780M | Comment |
|---|---|---|
| DLSS Super Resolution | Par traduction | FSR 4 Lite, FSR 3.1, FSR 2.2 ou XeSS |
| DLSS Frame Generation | Par traduction, seulement si le jeu en a déjà | FSR Frame Generation, non testé |
| Ray Reconstruction | Impossible | Le jeu garde son débruiteur normal |
| Neural Rendering | Impossible dans un jeu | La page « Image neuronale » traite une capture, hors du jeu. Ce n'est pas un équivalent |
| « DLSS 6 » | Rien de démontré, rien de promis | |

Quatre verdicts sont possibles (pris en charge, par traduction, autre solution, impossible), et chacun indique sa preuve : **démontré sur ce PC**, documenté, non vérifié, ou échec. « Démontré » n'apparaît qu'après un essai réussi avec ta carte et ton pilote actuels.

## Installation

1. Lance `NVIDIA-Bridge-Setup-0.1.0.exe`. Aucun droit administrateur n'est demandé et .NET est déjà inclus.
2. L'installeur n'est pas signé : Windows peut afficher « Windows a protégé votre ordinateur ». Compare alors son SHA-256 avec celui qui t'a été donné, puis choisis « Informations complémentaires » et « Exécuter quand même ».

Il faut Windows 10 ou 11 en 64 bits et un pilote AMD récent.

## Utilisation

1. **Moteurs et DLL** : appuie sur « Télécharger ». OptiScaler vient de sa page GitHub officielle et son empreinte SHA-256 est vérifiée.
2. **Tableau de bord** : appuie sur « Lancer l'essai ». Tu vois quels moteurs marchent, leur coût en millisecondes et une comparaison d'images.
3. **Jeux** : choisis un jeu, puis « Activer ». Lance-le et active DLSS dans ses options graphiques.
4. Reviens dans l'application : elle lit le journal du moteur et indique lequel a vraiment tourné.
5. **Restaurer l'original** remet le jeu dans son état de départ.

Réservé aux jeux **solo**. Si un anti-triche est repéré, l'installation est bloquée. Un anti-triche peut aussi ne pas être repéré : n'active rien dans un jeu en ligne.

### Si ça ne marche pas

- **DLSS n'apparaît pas dans le jeu** : règle « Carte montrée au jeu » sur NVIDIA, puis « Réappliquer ». Sinon, essaie un autre « Fichier d'accroche ».
- **Le jeu ne démarre plus** : « Restaurer l'original ». Si le jeu a été mis à jour, le fichier du jeu n'est jamais écrasé et l'application le signale.
- **Détails** : page « Journal et sauvegardes », ou `%LOCALAPPDATA%\NvidiaBridge\journaux`.

## Sécurité des fichiers

- Chaque fichier remplacé est copié avant, avec son empreinte. La copie est relue avant toute modification du jeu.
- Une installation interrompue (coupure de courant) est annulée au démarrage suivant.
- À la désinstallation, tous les jeux encore modifiés sont restaurés. Les sauvegardes sont conservées.
- Les DLL NVIDIA ne sont jamais téléchargées. Celles que tu ajoutes doivent porter une signature NVIDIA valide.
- Le pilote et le registre graphique ne sont jamais modifiés. L'identité NVIDIA n'est montrée qu'au jeu choisi.

## Architecture

```
native/probe/      Sonde C++ : lit la carte, puis joue le rôle d'un jeu qui demande du DLSS
src/Core/          Toute la logique, sans interface
  Gpu, Probe         détection de la carte, essais réels
  Features           verdicts et preuves
  Games              Steam, Epic, analyse DirectX / DLSS / anti-triche
  Engines            moteurs (ICompatEngine) : OptiScaler, NeuralHub (détection)
  FileTransaction    sauvegarde, installation, restauration
  Runtimes           bibliothèque de DLL : version, SHA-256, signature
  Neural             moteurs de calcul (INeuralBackend) : ONNX Runtime, DirectML ou processeur
  Performance        charge, mémoire, shaders, conseils
  Bridge             relie tout pour l'interface
src/App/           Interface WPF
tests/             Tests automatiques
installer/         Installeur NSIS
```

Pour ajouter un moteur de jeu, implémente `IGameEngine` ; pour un calcul neuronal, `INeuralBackend`.

## Construire et tester

Il faut le SDK .NET 10 et NSIS 3. La sonde est déjà compilée dans `native/probe/bin` ; `native/probe/build.sh` la recompile avec MinGW-w64.

```bash
dotnet test tests        # tests rapides
./construire.sh          # application + installeur dans release/
```

`NVBRIDGE_E2E=1 dotnet test tests`, sous Windows, ajoute l'essai complet : téléchargement d'OptiScaler, essais des moteurs, puis activation et restauration d'un faux jeu, deux fois. La CI (`.github/workflows/nvidia-bridge.yml`) le fait à chaque modification. Elle installe aussi l'application, appuie sur ses boutons (`--visite`), photographie les pages et la désinstalle.

Ces machines n'ont pas de carte graphique. Rien n'a encore été essayé sur une vraie Radeon 780M.

## Licences

Voir [`THIRD_PARTY.md`](THIRD_PARTY.md).
