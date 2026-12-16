# Canapé

Lecteur IPTV **gratuit** pour Fire TV / Android TV, compatible **Xtream Codes**
(adresse du serveur + identifiant + mot de passe, ou lien M3U complet).
Inspiré de Tivimate, sans version payante.

## Fonctions (v0.2)
- Connexion Xtream, ou collage direct du lien M3U (`get.php?username=…&password=…`)
- TV en direct : menu latéral, catégories (le survol sélectionne), chaînes avec logo,
  programme en cours et barre de progression, panneau « Maintenant / Ensuite »
- Lecteur direct : ▲▼ ou CH+/CH− zapper · OK ou ◀ liste des chaînes par-dessus l'image ·
  ▶ infos · Menu bascule TS/HLS · chiffres = aller au numéro · Retour
- Reprise automatique : le focus revient sur la dernière chaîne regardée
- 2 nouvelles tentatives automatiques si le flux coupe, messages d'erreur clairs
- Films (VOD) : grille d'affiches par catégorie, lecture avec contrôles standards
- Démarrage instantané grâce au cache des listes, rafraîchi en arrière-plan

## Sécurité
- Mot de passe chiffré (AES-256-GCM, clé non extractible dans l'Android Keystore)
- Aucune sauvegarde cloud ni transfert d'appareil des données de l'app
- Aucune URL (qui contient le mot de passe) n'est journalisée ni affichée dans les erreurs
- Identifiants encodés dans les URL ; schémas locaux (`file:`, `content:`…) refusés
  pour le serveur comme pour les logos ; extensions de fichiers filtrées
- HTTPS : seuls les certificats système sont acceptés. HTTP reste autorisé car la
  quasi-totalité des fournisseurs Xtream n'offrent que HTTP
- Clé de signature fixe dans `app/signing/` : le dépôt doit rester **privé**

## Tests
`./gradlew testDebugUnitTest` : 18 tests (analyse JSON tolérante, saisie, encodage des
URL, authentification sur serveur simulé, absence du mot de passe dans les erreurs).

## Compiler
- **GitHub Actions** : chaque push sur `main` lance tests + lint + compilation
  et publie l'APK (onglet *Actions* → artefact `Canape-apk`).
- **Android Studio** : ouvrir le dossier, puis *Build → Build APK(s)*.

## Feuille de route
1. Guide EPG complet en grille (xmltv.php), favoris, recherche
2. Séries, reprise de lecture des films
3. Replay / catch-up, plusieurs playlists, contrôle parental
4. Multi-vue, enregistrement, décodeur FFmpeg (AC3/DTS)
