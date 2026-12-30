# HexCloud

[<img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54">](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Chibisueru/HexCloud)
[<img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="54">](https://flutterhex.com/fdroid/repo?fingerprint=EE6FEF6EC23445861EC0107227437107D6BDE2D4D4A6F69C238A873F0AE85205)

The F-Droid button adds my repo, `https://flutterhex.com/fdroid/repo` (fingerprint `EE6FEF6EC23445861EC0107227437107D6BDE2D4D4A6F69C238A873F0AE85205`), which has all my Android apps. Both get you updates automatically.

A cloud-drive app for **Android, Linux and Windows** (Material 3, Jetpack Compose / Compose
for Desktop) for your own [Nextcloud](https://nextcloud.com) server. Phones and computers
signed in to the same account share one drive, with a built-in video player that plays every
sound format and styled subtitles, and a music library.

- **Folders**: create, rename, move and delete folders and files, nested as deep as you like,
  with breadcrumbs, search, sorting and a list or grid view.
- **View in the app, no download needed**: video and audio stream straight from the server and
  you can seek anywhere. Images open with pinch-zoom, PDFs and text files render in the app.
  Anything else can be opened in another app or shared.
- **Audio tracks and subtitles**: pick the audio track or subtitles of videos that have several,
  or a subtitle file (.srt, .vtt, .ass) from the same folder; one named like the video turns on
  by itself. Styled subtitles (ASS/SSA) show as made: in the video's own fonts, with their colors,
  places and animation. Fonts (.ttf, .otf) in the video's folder are used too. During playback a tap hides the title bar, controls and system bars.
- **Any file size**: big files upload in chunks and resume after a dropped connection.
- **Works on all your devices**: it's your Nextcloud, so the web interface and other Nextcloud
  apps see the same files. Folders on external storage show up too.
- **Background transfers**: uploads and downloads run one after another in a queue that keeps
  going with the screen off. The notification shows two bars: files done and the current file.
  **Transfers** (the ⇅ button at the top of Drive) lists everything, with cancel and retry. Optional **Wi-Fi only** mode.
- **App lock**: optional PIN, with fingerprint/face unlock. The PIN always works as a fallback.
- **Upload a whole folder**: *New → Upload a folder* recreates the folder and all its subfolders.
- **Music library** (the Music tab): songs, albums, artists, playlists, folders and liked songs
  from the drive folders you choose (subfolders included), with search, sorting and shuffle.
  Titles, artists and covers are read from the songs once, by default on Wi-Fi only; playlists
  and what's been read are shared between your devices.
- **Music player**: cover art and tags, queue, shuffle, repeat and likes. Pull the small player up
  for the whole one, and pull that up for what plays next; swipe between the library's pages. It keeps playing in the background with lock-screen and
  notification controls, and a mini player sits above the tabs.
- **Photos and videos swipe together**: swipe from a photo to a video and on, in the folder's order.
- **Share to the app**: "Share → HexCloud" from any app uploads files into a folder you pick.
- **Select several items** (long-press) to download, move, favorite or delete them together.
- **Trash**: deleted items can be restored for 30 days (with an instant Undo).
- **Camera backup**: new photos and videos from DCIM/Camera upload automatically, optionally
  only on Wi-Fi and while charging.
- **Favorites and Recent** shortcuts at the top of My Drive.
- Five views (list, compact list, grid, large grid, gallery) and six sort orders.
- Material You dynamic color, light/dark theme, edge-to-edge, predictive back.
- Requires **Android 16 (API 36) or newer**.

### Desktop app (Linux and Windows)

The same drive on your computer, with the same folders, favorites and trash:

- **Downloads**: `.deb` (Debian, Ubuntu, Mint…), `.rpm` (Fedora, openSUSE…),
  `.pkg.tar.zst` (Arch, Manjaro…), a `.flatpak` (any distribution), and for Windows an `.msi` installer, on the
  [releases page](https://github.com/Chibisueru/HexCloud/releases). Java is bundled;
  nothing else to install. 64-bit only. On Linux it needs glibc 2.34+ and OpenSSL 3
  (Ubuntu 22.04+, Debian 12+, Fedora 35+, current Arch).
- **Drag and drop** files or whole folders onto the window to upload them (folders keep their
  structure, subfolders included). Or use **Upload → Files…/Folders…**.
- Click opens a folder or file. Select with the checkbox that appears on hover, **Ctrl**-click,
  **Shift**-click or **Ctrl+A**; right-click for the menu. **Delete** trashes, **F2** renames,
  **Backspace** goes up.
- **Built-in players, no other apps needed**: videos and music play in the app (FFmpeg is
  bundled, so practically every format works: MP4, MKV, WebM, MOV, AVI, MP3, FLAC, Opus, Ogg,
  AAC/M4A, WAV, ALAC…). They stream straight from the server, so they start at once and you can
  seek anywhere; when the download can't keep up, playback pauses to buffer instead of
  dropping the picture. **Audio tracks and subtitles** (the video's own, a subtitle file from the
  same folder or from your computer) are in the player's menu, styled ones (ASS/SSA) in their own fonts; portrait phone videos show
  upright. Images (mouse-wheel zoom), PDFs and text files open in the app too; **←/→**
  steps through the folder, **Space** plays/pauses. In a video, **←/→** go back or on 5 seconds and
  **↑/↓** change the volume, which goes up to 200 % to boost quiet videos (red past 100 %);
  double-click the left or right third of the picture to go back or on 5 seconds, the middle for
  fullscreen. The mouse pointer hides with the controls.
- **Music library and player**: the same Music tab as on Android, with playlists, likes, queue,
  shuffle and repeat, and a mini player at the bottom of the window that keeps playing while you browse.
- **Keeps working when closed**: closing the window leaves the app in the tray, so uploads,
  downloads and music go on. Click the tray icon or start the app again to bring it back; quit
  from the tray menu, *Settings* or with **Ctrl+Q**. Can be turned off in Settings.
- Downloads go to your Downloads folder (changeable in Settings).
- **Colors follow your desktop**: light/dark mode and the accent color (GNOME, KDE, Windows,
  or an accent set in GTK 4's gtk.css by matugen/pywal), or the whole wallpaper palette of
  iNiR / illogical-impulse.
- Installing on Arch from the package file: `sudo pacman -U hex-cloud-*.pkg.tar.zst`.
  On Debian/Ubuntu: `sudo apt install ./hex-cloud_*.deb`. On Fedora:
  `sudo dnf install ./hex-cloud-*.rpm`. Flatpak: `flatpak install --user hex-cloud.flatpak` (it signs
  in separately from a natively installed copy).
- Windows: the installer isn't code-signed, so SmartScreen warns on first run
  (*More info → Run anyway*).

## Setup (once)

1. Enter your server's address (for example `https://cloud.example.com`) and tap **Sign in**.
2. Your browser opens your Nextcloud's login page. Log in and allow access.
3. The app gets its own app password; your real password never reaches it. You can revoke it in
   Nextcloud under *Settings → Security → Devices & sessions*, or with *Settings → Sign out* in
   the app.

## Build

```bash
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug         # install on a connected phone
```

You need JDK 17+ and the Android SDK with platform 37 (`local.properties` → `sdk.dir`).

Desktop app (`desktop/`):

```bash
./gradlew :desktop:run                          # run it
./gradlew :desktop:createDistributable          # app image (Linux packages are built from it)
packaging/linux/build-packages.sh desktop/build/compose/binaries/main/app/HexCloud 2.0.0 dist
./gradlew :desktop:packageMsi                   # on Windows
./gradlew -PdesktopOnly=true :desktop:test      # without configuring the Android app
packaging/libass/build.sh                       # libass, for styled subtitles (see the script; plain text without it)
desktop/make-media-samples.sh                   # test files for the player tests (needs ffmpeg)
```

Packages can only be built for the OS you're on (Windows installers on Windows). Gradle
downloads a Temurin JDK 21 for the bundled runtime. The GitHub Actions workflow
`.github/workflows/desktop.yml` builds all of them. The `.deb`/`.rpm` (needs `dpkg-deb` and
`rpmbuild`) and `packaging/arch/PKGBUILD` repackage the Linux app image, with the menu entry and
icons as package files so upgrades keep them.

Signed release builds read the signing key from `local.properties`, which is never committed:

```properties
release.storeFile=/path/to/your-release.jks
release.storePassword=...
release.keyAlias=...
release.keyPassword=...
```

Then run `./gradlew assembleRelease`. Without these lines the release APK is left unsigned.

## How it works

The app talks to Nextcloud directly over WebDAV, with [OkHttp](https://square.github.io/okhttp/).

| Piece | Where |
|---|---|
| Nextcloud client: listing, uploads (chunked), downloads, trash, previews, login | `shared/…/nextcloud/Nextcloud.kt` |
| The signed-in account | `nextcloud/Cloud.kt` (Android and desktop) |
| Keeping the local copy of the folder tree in step with the server | `data/CloudSync.kt` (Android), `data/Drive.kt` (desktop) |
| ExoPlayer `DataSource` that streams with HTTP range requests | `player/CloudDataSource.kt` |
| Transfer queue (Room) and the foreground service that works through it | `transfer/` |
| PIN lock and biometrics | `security/` |
| Camera backup (WorkManager job watching MediaStore) | `backup/CameraBackup.kt` |
| Screens | `ui/setup`, `ui/browser`, `ui/transfers`, `ui/viewer`, `ui/settings`, `ui/security` |
| Desktop app (FFmpeg player, local streaming server) | `desktop/` |

**The folder tree** is read from the server folder by folder and kept in a local database, so
the app opens at once and works offline for browsing. Changes made in the app go to the server
right away, in order; then the tree is reloaded and the server's version wins.

**The music library** (playlists, likes, read tags) is saved on the server as
`/.hexcloud/music.json` and merged three ways, so all your devices share it. Folders whose names
start with a dot are hidden, as in Nextcloud's web interface.

**Streaming**: the players read the file with HTTP range requests, so playback starts at once
and seeking jumps straight to the new position. On Android, sound formats the phone can't
decode itself (AC3, E-AC3, DTS, TrueHD) are decoded with FFmpeg.

## Limits and caveats

- **The PIN protects the app's screens, not its files.** It stops someone with your unlocked
  phone from opening the drive. It doesn't encrypt the app password stored by the app.
- **The app password is stored on the device** (app-private, excluded from backups) so you stay
  signed in. Revoke it in Nextcloud if a device is lost.
- **Uploads need free space** on Android: the system only hands out the file's content, not a
  path, so each file is copied into the app's cache before upload and deleted afterwards.
- If the same file is changed in two places before syncing, the server's version wins.
