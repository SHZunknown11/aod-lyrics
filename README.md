# AOD Lyrics

Synced lyrics for the song playing in **YouTube Music**, shown on a battery-friendly
lock-screen page that takes over when the screen turns off.

Android 8.0 or newer, any brand · Kotlin · no third-party libraries · tested on an Oppo Reno 12 Pro (ColorOS 16 / Android 16)

## Download

**[Download AodLyrics.apk](https://github.com/SHZunknown11/aod-lyrics/releases/latest/download/AodLyrics.apk)**
(always the latest version) or scan this with your phone's camera:

<img src="docs/download-qr.png" alt="QR code linking to the latest AodLyrics.apk" width="160">

1. Open the downloaded file. If the phone asks, allow your browser or Files app to
   **install unknown apps** (Android asks once).
2. Open **AOD Lyrics**, go to **Settings → Setup** and tap each button until it shows ✅:
   notifications, notification access, battery not optimised, showing over the lock screen.
   The Setup card also says what your phone's brand needs to keep it running.
3. Play a song in YouTube Music and lock the phone.

New versions install over the old one; your settings and saved lyrics stay. Older versions are
on the [Releases](https://github.com/SHZunknown11/aod-lyrics/releases) page.

Works on every brand for the lyrics page and directions. The extra lyric line in the phone's own
always-on display needs an AOD that shows what's playing (tested on OPPO/OnePlus/realme ColorOS).

## Features

- Follows YouTube Music automatically (song, position, pause, seek) through Android's media sessions.
- Synced lyrics from [LRCLIB](https://lrclib.net), saved on the phone after the first play.
- Full lyrics page as your always-on display: black screen, time and date, a lyrics column
  that glides up line by line. Nothing is redrawn between lines.
- Always on (default), or only when you wake the screen; sleep timer; hands back to the phone's
  own AOD when the phone lies still. Brightness follows the room light.
- Optional: a short lyric line in the phone's own always-on display (tested on ColorOS 16).
- Google Maps directions while navigating, only when you want them (per-trip Show
  button, setting or Quick Settings tile): the next turn over a tilted road map drawn only as
  edges on black, with street names, a route line and a speedometer; lyrics below.
- Double-tap or swipe up to close; closes on unlock, in a pocket, or when the music stops.
- Persian and other right-to-left lyrics, with matching across Persian and Latin spellings.
- Sync lyrics yourself for songs that have none, and share them on LRCLIB.
- Approximate timing when only plain lyrics exist.
- Per-song timing nudge, tap a line to jump to it.
- Also: lyrics as a lock-screen notification or as a media card (for phones whose own AOD shows them).

## Updates, settings and diagnostics

- **Updates:** publish a new release (below) and bump `latest_version_code` in `config.json`; phones
  show an "Update available" card that opens the download. People install it themselves.
- **Remote settings:** `config.json` in this repo holds a notice to show, the latest-version info,
  the diagnostics endpoint, and feature switches. Edit it on GitHub and every phone picks it up.
- **Diagnostics:** opt-in, anonymous problem reports (device, Android, app version, language/country,
  error log — never location or anything identifying). They go to a Cloudflare Worker that forwards
  them to Telegram; see [`server/README.md`](server/README.md).

## How it works

| File | What it does |
|---|---|
| `LyricsListenerService.kt` | Notification-listener service Android keeps alive; hosts the engine |
| `LyricsEngine.kt` | Follows the player, schedules each line change (no polling), opens the lock-screen page |
| `LyricsRepository.kt` | Lookup order + on-phone cache |
| `LrclibClient.kt` | LRCLIB search and matching by duration |
| `YtMusicClient.kt` | Optional, unofficial YouTube Music lyrics (off by default, personal use only) |
| `TextMatch.kt` | Persian-aware text normalising, Finglish spelling, title similarity |
| `SyncActivity.kt` | Tap-to-sync screen and LRCLIB sharing |
| `TitleCleaner.kt` | Turns "Artist - Song (Official Video) \| Movie" into a clean search |
| `LrcParser.kt` | Reads `[mm:ss.xx]` synced lyrics |
| `FakeAodActivity.kt` | The lock-screen lyrics page |
| `AodViews.kt` | Picks a colour from the album art for the notification |
| `Displays.kt` | The AOD line (second player + silent audio) and the notification fallback |
| `NavState.kt`, `NavViews.kt` | Google Maps directions: reader, Show prompt, Quick Settings tile |
| `MainActivity.kt` | Lyrics and Settings screens |
| `DebugReceiver.kt` | USB-only test hook (DUMP permission) |

## Build and run (Windows)

1. Connect the phone with USB debugging on.
2. Double-click **`Build and install.bat`**. The first run downloads Java 17, the Android SDK
   tools and Gradle (~1 GB) into `%LOCALAPPDATA%\AodLyricsTools`, then builds, installs and opens the app.
3. On the phone, open **Settings** in the app and tap each Setup button until it shows ✅.

`Push to GitHub.bat` publishes the newest commits and version tags with your own git login.
Other scripts: `Record phone log.bat` (app log to `logs\phone-log.txt`),
`Start background helper.bat` and `Run phone commands.bat` (scripted testing).

With Android Studio instead: File → Open this folder → Run.

## Versions and releases

- The version lives in **`version.properties`** (`VERSION_NAME`, `VERSION_CODE`) and is shown
  at the bottom of the app's Settings.
- Every change is listed in **`CHANGELOG.md`**.
- To release: bump both values, add a changelog entry, commit, then
  `git tag vX.Y.Z && git push origin main --tags`.
  GitHub Actions publishes **`download/AodLyrics.apk`** on the **Releases** page (as
  `AodLyrics-X.Y.Z.apk` and as `AodLyrics.apk` for the always-latest link). That APK is built by
  `Build and install.bat` and signed with the permanent key in the `AodLyrics-signing` folder next to
  this project; keep a backup of that folder, and never add it to the repository.
- Every push to `main` is built too; the APK is under the workflow run's artifacts.

## Notes

- Lyrics are fetched at runtime and never stored in this repository. They are copyrighted:
  check licensing before distributing the app.
- The YouTube Music lyrics fallback uses an unofficial API against YouTube's terms. Remove it
  before any public release.
