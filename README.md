# Yahya Player

Lecteur IPTV **Android TV / Fire TV** simple : colle un lien **M3U / M3U8**, et zappe tes chaînes au boîtier (ExoPlayer/Media3, donc pas de blocage navigateur).

> ⚠️ C'est une application **Android**. Elle ne fonctionne **pas** sur une TV Samsung Tizen. Il faut un boîtier/clé **Android TV** ou **Fire TV**.

## Fonctions
- Charger une playlist par lien M3U/M3U8 (mémorisée)
- Liste des chaînes navigable à la télécommande (D-pad)
- Recherche par nom ou groupe
- Lecture HLS (.m3u8) et flux directs (.ts) via Media3 ExoPlayer

## Installer l'APK
1. Onglet **Actions** du dépôt → dernier build réussi → télécharge `yahya-player-apk`,
   ou va dans **Releases** → `app-debug.apk`.
2. Sur le boîtier Android, autorise les sources inconnues.
3. Installe l'APK (ex. via l'app **Downloader** en pointant l'URL du fichier, ou par USB).

## Compilation
GitHub Actions compile l'APK automatiquement à chaque push (voir `.github/workflows/build.yml`).
L'APK est en debug, donc directement installable.
