# Canapé

Lecteur IPTV **gratuit** pour Fire TV / Android TV, compatible **Xtream Codes**
(adresse du serveur + identifiant + mot de passe, ou lien M3U complet).
Inspiré de Tivimate, sans version payante.

## Interface (v0.9)
- **Menu latéral** fin, déplié quand on y entre. Retour : contenu → menu → accueil → Fire TV.
- **Accueil** : la dernière chaîne en un appui, films et séries à finir, sport en direct, nouveautés.
- **TV** : catégories, chaîne survolée en grand (programme, suite, aperçu vidéo), liste avec le programme
  en cours de chaque chaîne.
- **Guide** en grille, avec choix de la catégorie et retour à maintenant.
- **Films, séries, sport, recherche, réglages** : même structure, même place pour les titres et l'heure.
- Règle unique de focus : l'élément survolé est ivoire à texte sombre ; l'orange signifie « en cours ».

## Télécommande
| Touche | Listes | Direct | Film |
|---|---|---|---|
| OK | ouvrir | liste des chaînes | pause |
| OK long | favori ou options | options | |
| Haut / bas | se déplacer | zapper | commandes |
| Gauche / droite | se déplacer | liste / infos | ∓ 10 s (plus vite si maintenu) |
| ⏪ / ⏩ | page (guide : ∓ 2 h) | ⏪ chaîne d'avant | ∓ 10 s |
| Lecture/pause | | favori | pause |
| Menu | | options | commandes |
| Chiffres | | aller à la chaîne | |

Dans la liste du lecteur direct : gauche = catégories, droite = options.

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
`./gradlew testDirectDebugUnitTest` : analyse des données, sécurité, et parcours complet de l'app à la
télécommande (`RemoteControlTest`, Robolectric) avec des captures dans `app/build/captures`.
Sur une pull request, elles arrivent dans la pré-release `captures`, avec un APK d'essai signé.

## Compiler
- **GitHub Actions** : chaque push sur `main` lance tests + lint + compilation
  et publie l'APK (onglet *Actions* → artefact `Canape-apk`).
- **Android Studio** : ouvrir le dossier, puis *Build → Build APK(s)*.

## Reste à faire
Multi-vue, enregistrement, décodeur FFmpeg (AC3/DTS).
