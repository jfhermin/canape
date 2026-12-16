# Lecteur IPTV pour Fire TV

Lecteur IPTV gratuit pour Fire TV / Android TV, compatible **Xtream Codes**
(URL du serveur + identifiant + mot de passe). Inspiré de Tivimate, sans version payante.

## Stack
- Kotlin, Jetpack Compose for TV (`androidx.tv.material3`), navigation 100 % télécommande
- Media3 / ExoPlayer (flux TS et HLS), OkHttp partagé entre API et lecture
- Cache disque des listes : démarrage instantané, rafraîchissement en arrière-plan

## Fonctions du MVP (v0.1)
- Connexion Xtream (accepte aussi l'URL M3U complète `get.php?username=…&password=…`)
- TV en direct : catégories, liste des chaînes avec logo et programme en cours,
  bandeau « Maintenant / Ensuite »
- Lecteur direct : ▲▼ ou CH+/CH− pour zapper, OK = infos, Menu = bascule TS/HLS
- Films (VOD) : grille d'affiches par catégorie, lecture avec contrôles standards
- Identifiants saisis dans l'app et stockés uniquement sur l'appareil

## Feuille de route
1. Guide EPG complet en grille (xmltv.php), favoris, dernière chaîne au démarrage
2. Séries, recherche globale, reprise de lecture des films
3. Replay / catch-up, plusieurs playlists, contrôle parental
4. Multi-vue, enregistrement, décodeur FFmpeg (AC3/DTS)

## Compiler
- **GitHub Actions** : chaque push sur `main` produit l'APK (onglet *Actions* → artefact `LecteurIPTV-apk`).
- **Android Studio** : ouvrir le dossier, puis *Build → Build APK(s)*.

## Installer sur la Fire TV
1. Fire TV : *Paramètres → Ma Fire TV → Options pour les développeurs* → autoriser
   les applications de sources inconnues (pour l'app **Downloader**).
2. Installer **Downloader** depuis l'Appstore Amazon.
3. Dans Downloader, saisir l'URL de l'APK (ou utiliser `adb install` depuis un ordinateur).

L'APK est signé avec une clé fixe (`app/debug.keystore`), donc les mises à jour
s'installent par-dessus sans perdre la connexion.
