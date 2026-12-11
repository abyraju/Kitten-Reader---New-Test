# Install from your phone

1. Open the repository on github.com → **Actions** → **Build APK** → **Run workflow**.
2. Wait for the green tick (about 10 minutes), then open **Releases** → **latest** → download **KokoroReader.apk**.
3. Open the downloaded file and allow "install unknown apps" for your browser when asked.

The first launch unpacks the voice (about a minute, once). This app installs next to any older KittenReader.

## Updating

Every build is signed with the same key and has a higher version number, so you can install a new APK **over** the old one
(your library, progress, settings and custom voices are kept). If Android ever says "App not installed", the installed app was
signed with a different key: uninstall it once, then install again. After that, updates always work.
