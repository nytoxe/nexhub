# RedSnap

Application Android (Kotlin, Jetpack Compose) qui prépare une photo de la galerie au format Snap
puis l'ouvre dans Snapchat. Pas de compte, pas de publicité, pas de serveur : l'app n'a même pas
la permission d'accéder à Internet.

- Android 10 et plus, optimisée pour le Redmi 15 5G (ARM64, HyperOS, écran 1080×2340).
- APK prêt à installer : [`apk/RedSnap-1.1.0.apk`](apk/RedSnap-1.1.0.apk).

## Installer sur le téléphone

1. Copie ou télécharge `RedSnap-1.1.0.apk` sur le téléphone, puis ouvre-le.
2. HyperOS demande d'autoriser l'installation depuis cette source : accepte pour l'app utilisée
   (navigateur, Fichiers…).
3. Au premier partage, HyperOS peut demander si RedSnap a le droit d'ouvrir Snapchat : accepte.

## Obtenir un vrai Snap

RedSnap a trois façons d'ouvrir Snapchat.

| Mode | Ce qui se passe | Condition |
| --- | --- | --- |
| **Snap direct** (Creative Kit Lite) | La photo s'ouvre en plein écran dans l'éditeur de Snaps, puis s'envoie à tes amis comme un Snap. | Un Client ID gratuit |
| **Lens** (par défaut) | La photo est enregistrée dans la galerie et Snapchat s'ouvre. Tu la choisis dans une Lens « camera roll », puis tu prends le Snap. Résultat à vérifier : il dépend de la Lens. | Aucune |
| **Chat** | La photo est transmise par le partage Android. Constaté : elle arrive comme une image de chat. | Aucune |

Pour activer le mode Snap direct, une seule fois :

1. Ouvre <https://kit.snapchat.com/>, connecte-toi avec ton compte Snapchat (adresse e-mail vérifiée)
   et crée une organisation.
2. Crée un projet **Snap Kit** avec un nom unique.
3. Dans **Platform Identifiers**, choisis *Staging* et *Android*, puis ajoute `com.redsnap.app`.
4. Dans **Demo Users**, ajoute ton pseudo Snapchat. Active **Creative Kit**.
5. Copie le **Client ID public de Staging** et colle-le dans RedSnap, écran « Connexion Snapchat ».

Le mode Staging fonctionne pour 30 pseudos au maximum, tous membres de l'organisation. Pour ouvrir
l'app à tout le monde, il faut l'accord de Snap (Client ID *Production*).

### Limites

- Snap documente que la photo arrive dans l'éditeur et peut être envoyée à des amis, mais ne garantit
  nulle part l'apparence côté destinataire (carré rouge, mention éventuelle de la provenance).
- RedSnap ne sait pas si l'envoi a été terminé dans Snapchat. L'app affiche donc « transmise », jamais
  « envoyée ».
- RedSnap ne simule pas l'appareil photo et n'écrit aucune métadonnée dans l'image.
- Les règles de Snap interdisent les noms qui prêtent à confusion avec ses produits. « RedSnap » convient
  à un usage personnel, mais pourrait être refusé pour un Client ID *Production* ou sur le Play Store.

## Compiler

Avec Android Studio : ouvre le dossier `RedSnap`, attends la synchronisation, puis
**Build > Generate App Bundles or APKs > Generate APKs**.

En ligne de commande (JDK 17 ou plus récent, SDK Android 36) :

```sh
./gradlew assembleRelease      # APK : app/build/outputs/apk/release/
./gradlew testDebugUnitTest    # tests
./gradlew recordRoborazziDebug # tests + captures dans app/build/screenshots/
```

### Signature

Android n'accepte une mise à jour que si elle est signée avec la même clé que la version installée.
Pour garder celle de l'APK fourni, place à la racine du projet `redsnap-release.jks` et
`keystore.properties` (livrés à part). Ces fichiers sont ignorés par Git : ne les publie jamais.
Sans eux, l'APK est signé avec la clé de test d'Android Studio, et il faut désinstaller l'ancienne
version avant d'installer la nouvelle.

## Organisation du code

```
app/src/main/java/com/redsnap/app/
├── data/        traitement d'image, import, historique, réglages, partage Snapchat
├── ui/
│   ├── components/  boutons, viseur, miniatures
│   ├── screens/     accueil, préparation, recadrage, conversion, historique, connexion
│   └── theme/       couleurs et typographie
├── viewmodel/   état de l'app et enchaînement des étapes (MVVM)
└── utils/       calculs de cadrage, sans dépendance Android
```

| Sujet | Choix |
| --- | --- |
| Accès aux photos | Android Photo Picker, sans permission. « Ouvrir une autre galerie » passe par la Galerie Xiaomi. |
| Format produit | JPEG qualité 95, 9:16 exact, de 1080×1920 à 1440×2560 selon la photo. |
| Grandes photos | Décodage réduit au besoin (24 mégapixels au plus) pour ménager la mémoire. |
| Partage | `FileProvider`, lecture accordée à Snapchat pour la seule image envoyée. |
| Succès du partage | Annoncé seulement quand RedSnap est réellement passé en arrière-plan. |
| App fermée par HyperOS | La photo en cours et ses réglages sont retrouvés au retour. |
| Fichiers temporaires | Effacés à chaque changement de photo et au démarrage. Historique limité à 12 photos. |

Polices Unbounded et Manrope (licence OFL), icônes Lucide (licence ISC) : voir `licences/`.
