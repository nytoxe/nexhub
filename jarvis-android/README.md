# J.A.R.V.I.S

Assistant personnel Android en français : on lui parle, il répond à voix haute et il agit sur le téléphone, même pendant un jeu. Il demande Android 12 ou plus récent et un téléphone 64 bits (arm64).

## Installer l'APK

1. Copiez le fichier APK sur le téléphone et ouvrez-le avec l'application Fichiers.
2. Si Android bloque l'installation, autorisez « Installer des applications inconnues » pour Fichiers, puis recommencez.
3. HyperOS (Redmi, Xiaomi) peut lancer une analyse et afficher un avertissement : l'application ne vient pas du Play Store. Choisissez de continuer.

Il existe deux versions. **essentiel** : à installer en premier, sans lecture des messages reçus. **complet** : avec lecture des notifications et réponse, mais Google Play Protect peut en bloquer l'installation.

**Un réglage est grisé ?** Android protège certains accès pour les applications installées par fichier. Ouvrez la fiche de JARVIS dans les réglages, touchez les trois points en haut à droite, puis « Autoriser les paramètres restreints ».

## Mise en route

Dans JARVIS, ouvrez **Paramètres**, puis **Mise en route et autorisations** :

| Étape | Utilité |
| --- | --- |
| Micro | Vous entendre |
| Notifications | Minuteurs, rappels, bouton qui coupe l'écoute |
| Assistant par défaut | Reste actif en arrière-plan et repart après un redémarrage. JARVIS remplace alors Google ou Gemini comme assistant ; c'est réversible |
| Affichage par-dessus les applications | Montrer l'animation et votre texte en bas de l'écran, sans quitter le jeu |
| Batterie sans restriction | Éviter qu'Android arrête l'écoute |

Sur Redmi, activez aussi **Démarrage automatique** et, dans **Autres autorisations**, l'ouverture de fenêtres en arrière-plan. JARVIS ne peut pas vérifier ces deux réglages lui-même.

**Écoute permanente** s'active d'elle-même au premier lancement, dès que le micro est autorisé. Vous pouvez la couper dans Paramètres ou avec le micro en haut de l'écran Accueil. Le bouton **Essayer le mot-clé** montre en direct si « Jarvis » est reconnu. Ajustez la sensibilité si besoin.

## Relier une intelligence artificielle

Sans clé, seules les commandes simples fonctionnent : minuteur, lampe, volume, musique, heure, ouvrir une application. Pour discuter et enchaîner des actions :

1. Dans **Paramètres**, section **Intelligence artificielle**, choisissez un fournisseur : Google Gemini, Claude, OpenAI, Mistral AI, Groq, OpenRouter ou un serveur personnalisé.
2. Touchez « Créer une clé chez… », copiez la clé et collez-la dans JARVIS, puis **Enregistrer**.
3. OpenAI et Groq : touchez **Liste des modèles** et choisissez-en un.
4. Touchez **Tester**.

Avec OpenRouter, laissez **Rapide (conseillé)** ; il faut du crédit sur le compte. **Gratuit** n'en demande pas, mais il est plus lent, limité, et certains hébergeurs peuvent conserver les échanges.

L'usage peut être payant selon le fournisseur : vérifiez ses tarifs. Avec le modèle Claude proposé par défaut, Anthropic conserve les échanges 30 jours.

## Utiliser JARVIS

Dites la phrase d'une traite, ou touchez le cercle de l'écran Accueil :

- « Jarvis, mets un minuteur de cinq minutes »
- « Jarvis, réveille-toi »
- « Jarvis, ouvre Discord »
- « Jarvis, rappelle-moi demain à 18 heures de faire mes devoirs »
- « Jarvis, qu'est-ce que j'ai prévu aujourd'hui ? »
- « Jarvis, résume mes notifications »
- « Jarvis, lance une conversation avec moi » (« merci » pour terminer)

Avant d'envoyer un message ou d'ajouter un évènement à l'agenda, JARVIS lit ce qu'il va faire et attend « oui » ou **Confirmer**. Sans réponse, rien n'est fait.

| Écran | Contenu |
| --- | --- |
| Accueil | Cercle animé, état, dernier échange |
| Dialogue | Conversation écrite et vocale |
| Commandes | Actions rapides, minuteurs, rappels, tâches, exemples |
| Mémoire | Voir, ajouter, corriger, effacer les souvenirs |
| Historique | Conversations et actions réalisées, avec leur résultat |
| Services | Discord, notifications, agenda, contacts, Internet |
| Paramètres | IA, écoute, voix, données |

## Relier Discord

JARVIS utilise un **bot** qui vous appartient, jamais votre compte.

1. Dans **Services**, touchez **Ouvrir le portail Discord** et créez une application.
2. Dans l'onglet **Bot**, activez **Message Content Intent** et **Server Members Intent**.
3. Touchez **Reset Token**, copiez le jeton, collez-le dans JARVIS et enregistrez. Ne le partagez jamais.
4. Touchez **Vérifier**, puis **Inviter le bot** et choisissez votre serveur. Vous devez avoir le droit d'y ajouter un bot.
5. Touchez de nouveau **Vérifier** : le serveur doit apparaître.
6. Facultatif : indiquez votre identifiant Discord pour que JARVIS vous déplace d'un vocal à l'autre ou vous en déconnecte.

## Services facultatifs

- **Tavily** (Services, Internet) : recherche sur tout le web. Sans clé, elle se limite à Wikipédia et DuckDuckGo. Avec Claude, la recherche web est déjà intégrée.
- **ElevenLabs** (Paramètres, Voix de JARVIS) : voix en ligne, avec un compte ElevenLabs. Touchez **Charger mes voix** et choisissez-en une.

## Ce que JARVIS sait faire

**Sans configuration**, une fois les autorisations de base accordées : mot-clé, reconnaissance vocale et voix hors ligne, minuteurs, lampe, volume, commandes de lecture, ouverture d'applications, tâches, historique.

**Avec une clé d'IA** : conversation libre, demandes en plusieurs étapes, rappels à la voix, mémoire, SMS et appels préparés, partage de texte, itinéraires, réveils, météo, recherche et lecture de pages web.

**Avec une clé d'IA et un accès à autoriser dans Services** : lire les notifications et y répondre, agenda, contacts, luminosité, mode silencieux.

**Avec une clé d'IA et un bot** : lister serveurs, salons et membres, lire et envoyer des messages, y répondre, voir qui est en vocal.

### Limites réelles

- **Rejoindre un vocal Discord avec votre compte** : Discord ne le permet à aucune application. JARVIS ouvre le salon et vous touchez **Rejoindre**. Si vous êtes déjà en vocal, le bot peut vous déplacer, avec la permission « Déplacer des membres » et votre identifiant.
- **Le bot en vocal est muet et sourd** : il apparaît dans le salon, mais ne parle pas et n'écoute pas.
- **Messages privés Discord** : inaccessibles au bot. JARVIS ne voit que ceux reçus en notification.
- **Micro** : Android ne le partage pas toujours. Pendant un appel ou un vocal dans un jeu, JARVIS peut ne plus entendre ; il l'indique et réécoute ensuite.
- **Wi-Fi, Bluetooth, mode avion, localisation** : JARVIS ouvre l'écran, vous faites le réglage.
- **SMS et appels** : préparés seulement. Vous appuyez sur envoyer ou appeler.
- **Presse-papiers** : lisible uniquement quand JARVIS est ouvert à l'écran.
- **Fermeture forcée** : si HyperOS ferme JARVIS, l'écoute s'arrête. Une notification peut proposer de la relancer.

## Pas encore essayé sur un téléphone

L'application a été compilée, mais aucun essai n'a été fait, ni sur un téléphone ni sur un émulateur. Restent donc à vérifier :

- la fiabilité du mot-clé, surtout avec le son d'un jeu ;
- la vitesse et la qualité de la voix hors ligne. Si elle est trop lente, JARVIS passe à la voix du téléphone et le signale ;
- la consommation de batterie en écoute permanente ;
- l'affichage des écrans et du bandeau ;
- les échanges réels avec les fournisseurs d'IA, Discord et les autres services.

Si la batterie baisse trop vite, désactivez **Écouter écran éteint**.

## Confidentialité

- Le mot-clé est détecté sur le téléphone et le son n'est pas enregistré. La reconnaissance vocale est locale par défaut ; le choix **Service Google** utilise celle de Google.
- Réglages, mémoire et historique restent sur le téléphone et ne sont pas inclus dans les sauvegardes Android.
- Les clés sont chiffrées, jamais réaffichées ni écrites dans les journaux.
- Vos demandes, la conversation en cours, vos souvenirs et les contenus que vous faites lire (notifications, messages, pages) sont envoyés au fournisseur d'IA choisi.
- Chaque service peut être désactivé dans **Services**.

## Compiler soi-même

1. Installez [Android Studio](https://developer.android.com/studio) et ouvrez le dossier `jarvis-android`.
2. À la première ouverture, le projet télécharge automatiquement les moteurs vocaux et vérifie leur empreinte. Prévoyez une bonne connexion et quelques gigaoctets libres.
3. Lancez `./gradlew :app:assembleRelease` (`gradlew.bat` sous Windows). L'APK est créé dans `app/build/outputs/apk/`, dans `essentiel/release/` et `complet/release/`.

**Signature.** Android n'accepte une mise à jour que si elle est signée avec la même clé. Placez `jarvis.jks` et `keystore.properties` dans un dossier `signature/` à la racine du projet. Gardez-en une copie et ne les publiez jamais. Sans eux, l'APK reçoit une clé de développement et il faut désinstaller l'ancienne version, ce qui efface ses données.

## Organisation du code

Tout se trouve dans `app/src/main/java/app/jarvis/` :

| Dossier | Rôle |
| --- | --- |
| `ui/` | Écrans (Jetpack Compose) et ViewModels |
| `ai/` | Fournisseurs d'IA, consignes, commandes hors ligne |
| `voice/` | Micro, mot-clé, reconnaissance, synthèse vocale |
| `assistant/` | Déroulement d'un échange, service d'arrière-plan, bandeau |
| `automation/` | Outils, minuteurs, notifications, web |
| `integrations/` | Discord |
| `data/` | Base de données locale |
| `core/` | Réglages, clés chiffrées, texte et nombres français |

## Licences

JARVIS est prévu pour un **usage personnel et non commercial**, à cause du modèle de reconnaissance vocale.

- sherpa-onnx : Apache 2.0
- Modèle de reconnaissance française Kroko (Banafo) : licence communautaire, usage personnel et non commercial
- Voix Supertonic : voir `licences/Supertonic-LICENSE.txt`
- Polices Rajdhani et Orbitron : SIL Open Font License

Les textes disponibles sont dans `licences/`. JARVIS est un projet personnel, sans lien avec Marvel ou Disney.
