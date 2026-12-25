# NVIDIA Bridge — Rapport de faisabilité technique pour AMD Radeon 780M

Rédigé le 25/12/2026, **avant** l'écriture du code. La partie 9 a été ajoutée après les tests du MVP.

## 1. Conclusion en une minute

| Technologie demandée par le jeu | Sur Radeon 780M | Catégorie | Niveau de preuve |
|---|---|---|---|
| DLSS Super Resolution | Oui : l'appel DLSS du jeu est traduit vers FSR 3.1, FSR 4 « INT8 Lite » ou XeSS | **Traduction** | Code source lu, retours d'utilisateurs de 780M, test automatique (partie 9) |
| DLSS Frame Generation | Oui, dans les jeux DX12 avec Streamline 2 : traduite vers FSR Frame Generation | **Traduction** | Documenté par OptiScaler, pas démontré par nous |
| DLSS Multi Frame Generation (x3, x4…) | Non fourni | **Alternative** (moteur Frame Gen de NexHub, hors du jeu) | — |
| DLSS Ray Reconstruction | Pas avec le moteur retenu : pas de débruiteur équivalent | **Impossible** avec le moteur 0.9.5 | Code source lu |
| DLSS Neural Rendering (« DLSS 5 ») | Pas en temps réel utile. Des projets tiers l'exécutent, à environ 55 à 110 ms par image à très basse définition | **Alternative** hors jeu ; expérimental chez des tiers | Mesures de tiers, non vérifiées |
| « DLSS 6 » | Rien trouvé de publié | **Aucune promesse** | — |
| FSR 3.1, XeSS (voie logicielle) | Oui, directement | **Natif** | Documenté |

**La décision qui en découle.** Le MVP ne réécrit pas un traducteur DLSS. Il pilote **OptiScaler** (libre, GPL-3.0), qui fait déjà cette traduction dans des centaines de jeux, et ajoute ce qui manque à un utilisateur de 780M : analyse du jeu, réglages adaptés, sauvegarde et restauration, vérification des fichiers, et surtout une **sonde** qui prouve sur *ton* PC que la traduction marche au lieu de l'affirmer.

## 2. NeuralHub : ce que c'est vraiment

NeuralHub est le gestionnaire du projet [danielblnc/DLSS-NR-on-AMD](https://github.com/danielblnc/DLSS-NR-on-AMD) (version vue : Alpha 0.9.0, 18 novembre). Le dépôt a été cloné et lu.

- **Architecture** : ce n'est pas un traducteur. L'auteur décrit une « réimplémentation complète » des réseaux DLSS pour AMD (noyaux HIP, chemin Direct3D 12 pour RX 7000/9000), chargée dans le jeu par une DLL intermédiaire (Microsoft Detours).
- **Le code n'est pas publié.** Le dépôt ne contient que la licence, le README et la liste des composants tiers. On ne peut donc pas étudier l'intérieur, et la licence interdit la rétro-ingénierie.
- **Licence fermée** : interdiction d'inclure NeuralHub dans un autre outil, lanceur ou installateur. → *NVIDIA Bridge ne l'intègre pas et ne le télécharge pas ; il détecte sa présence et renvoie vers la page officielle.*
- **Matériel annoncé** : « RX 9000, 7000 et 6000 ». La 780M n'est **pas** citée. Un problème connu de la 0.9.0 concerne les puces intégrées : le Neural Rendering s'arrête sur les iGPU lents (plus de 200 ms par calcul).
- **Fichiers NVIDIA** : à fournir par l'utilisateur, depuis un jeu qu'il possède. `nvngx_dlssnr.dll` 310.8.0.0 ou plus récent (310.9.16 pour le modèle « CC »).

**AMDNR**, un autre projet tiers, annonce un support expérimental de la 780M et du Z1 Extreme. Chiffres rapportés par la presse : ~62 ms par exécution dans Shadow of the Tomb Raider sur ROG Ally ; 54,7 ms en 360p et 110,9 ms en 576p dans une autre mesure. Je n'ai pas pu ouvrir la source d'origine depuis cet environnement : à considérer comme **non vérifié**.

## 3. La Radeon 780M

| | Radeon 780M | Conséquence |
|---|---|---|
| Architecture | RDNA 3, `gfx1103` (Phoenix 0x15BF, Hawk Point 0x1900) | Direct3D 12, Shader Model 6.x, ray tracing présent mais lent |
| Unités de calcul | 12 | Environ 1/5 de la puissance de calcul brute d'une RX 9070 XT, moins encore en IA |
| Calcul IA | INT8 par produits scalaires et FP16. **Pas de FP8 matériel** (réservé à RDNA 4) | FSR 4 complet (FP8) exclu ; version INT8 Lite possible |
| Mémoire | Partagée avec le processeur (DDR5/LPDDR5X) | La bande passante est le premier frein : double canal indispensable |
| Tensor cores / Optical Flow NVIDIA | Absents | Les DLL NVIDIA ne peuvent pas s'exécuter telles quelles |

## 4. Les fichiers `nvngx_*.dll`

| Fichier | Rôle | S'exécute sur 780M ? |
|---|---|---|
| `nvngx_dlss.dll` | Super Resolution | Non. Inutile aussi pour la traduction : OptiScaler répond à sa place |
| `nvngx_dlssg.dll` | Frame Generation | Non (matériel et pilote NVIDIA) |
| `nvngx_dlssd.dll` | Ray Reconstruction | Non |
| `nvngx_dlssnr.dll` | Neural Rendering | Non. Des projets tiers en *lisent les poids* et refont le calcul autrement |

Copier ou renommer ces fichiers **n'active donc rien** sur AMD. NVIDIA Bridge les identifie, vérifie version, SHA-256 et signature numérique, et ne les télécharge jamais.

**Point juridique.** La [licence des SDK RTX](https://github.com/NVIDIA/DLSS/blob/main/LICENSE.txt) accorde l'usage du SDK DLSS pour des applications « for their use in systems with NVIDIA GPUs », et interdit la rétro-ingénierie. La traduction (partie 5) n'utilise aucun code ni poids NVIDIA. En revanche, extraire les poids de `nvngx_dlssnr.dll` pour les exécuter sur AMD est risqué juridiquement : **ce projet ne le fait pas**.

## 5. Super Resolution : la voie qui marche

Le jeu appelle l'interface NGX en donnant l'image basse définition, la profondeur, les vecteurs de mouvement et le décalage (*jitter*). FSR et XeSS ont besoin des mêmes données : on peut donc répondre à l'appel DLSS avec un calcul FSR. C'est une traduction réelle, pas un changement de nom de carte. Annoncer une carte NVIDIA au jeu sert seulement à faire apparaître l'option DLSS dans son menu.

Vérifié dans le code d'OptiScaler :
- Phoenix et Hawk Point (donc la 780M) reçoivent le modèle **FSR 4 INT8 Lite**, avec ce commentaire des auteurs : « not officially supported, we are adding support for them ».
- Version stable 0.9.5 : clé `[FSR] Fsr4ForceEnableInt8=3`. Version 0.10 en développement : clé `Fsr4GpuSupport=4`. NVIDIA Bridge n'écrit que les clés présentes dans le fichier livré.
- En DX12, le choix par défaut de la 0.9.5 est XeSS, pas FSR : il faut le régler explicitement.
- DX11 : FSR 2.2 natif, ou passage par DX12.

Coût relevé par des tiers sur 780M en 1080p : 3,2 ms (Performance) à 5,2 ms (Balanced, Cyberpunk 2077, 47,8 FPS). Or une image à 60 FPS dure 16,7 ms : **FSR 4 Lite n'est pas toujours rentable**, FSR 3.1 est plus léger. D'où une recommandation calculée à partir de la mesure faite sur le PC.

## 6. Frame Generation

- Traduction `DLSSG → FSR Frame Generation`, DX12 et Streamline 2 uniquement. Jeux Streamline 1 : module Nukem fourni avec OptiScaler.
- Aucune carte non-RTX 40/50 n'exécute la vraie DLSS-G.
- Sur une puce aussi modeste, la génération d'images **ajoute de la latence** et ne devient agréable qu'à partir d'environ 45 à 60 FPS réels. Désactivée par défaut.

## 7. Neural Rendering

Budget d'un jeu à 30 FPS : 33 ms, rendu compris. Les mesures de tiers sur cette puce (55 à 110 ms, pour des définitions de 360p à 576p) dépassent ce budget avant même d'afficher le jeu. L'affichage asynchrone masque une partie du problème au prix d'artefacts.

**Décision** : architecture à moteurs interchangeables avec, dans le MVP, un moteur **ONNX Runtime + DirectML** qui traite une image *hors du jeu* et mesure ce que la puce peut réellement calculer. Il ne prétend pas reproduire DLSS 5 : aucun modèle libre équivalent n'a été trouvé. Un meilleur modèle pourra être ajouté sans changer l'application.

## 8. Risques

- **Anti-triche** : OptiScaler et NeuralHub avertissent tous deux d'un risque de bannissement. NVIDIA Bridge **refuse** l'installation s'il détecte un anti-triche.
- **Mise à jour du jeu** qui remplace un fichier modifié : la restauration compare les empreintes et ne remet jamais un vieux fichier par-dessus un fichier neuf.
- **Compatibilité au cas par cas** : « détecté » ne veut pas dire « fonctionne ». L'application garde les deux informations séparées.
- **« NVIDIA » est une marque déposée** : le nom « NVIDIA Bridge » convient à un usage personnel, mais devrait changer avant une diffusion publique.

## 9. Résultats des tests du MVP

À compléter après les tests.

## Sources

[NeuralHub / DLSS-NR-on-AMD](https://github.com/danielblnc/DLSS-NR-on-AMD) (cloné, lu) · [OptiScaler](https://github.com/optiscaler/OptiScaler) (cloné ; versions 0.9.5 et développement) · [Stray sur ROG Ally, FSR 4.1 Lite](https://github.com/optiscaler/OptiScaler/discussions/1313) · [Mesures FSR 4 sur 780M](https://github.com/zgauthier2000/fsr4-shader-performance-overrides/blob/main/docs/gpu-support.md) · [Licence NVIDIA RTX SDKs](https://github.com/NVIDIA/DLSS/blob/main/LICENSE.txt) · [Streamline](https://github.com/NVIDIA-RTX/Streamline)

Lus seulement en résumé de recherche, pages non ouvertes : [AMDNR sur ROG Ally](https://allvesgames.com/en/amdnr-0-3-4-brings-dlss-5-to-rog-ally/) · [FSR 4.1.1 sur 780M, TechPowerUp](https://www.techpowerup.com/forums/threads/using-fsr-4-1-1-on-a-radeon-780m-igpu.350522/) · [nvngx_dlssnr.dll 310.8, TweakTown](https://www.tweaktown.com/news/113305/nvidias-dlss-5-neural-rendering-tech-has-been-found-in-the-first-publicly-accessible-game/index.html)
