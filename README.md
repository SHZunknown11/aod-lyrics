# AOD Lyrics

[![Android build](https://github.com/SHZunknown11/aod-lyrics/actions/workflows/build.yml/badge.svg)](https://github.com/SHZunknown11/aod-lyrics/actions/workflows/build.yml)
[![iOS build](https://github.com/SHZunknown11/aod-lyrics/actions/workflows/ios.yml/badge.svg)](https://github.com/SHZunknown11/aod-lyrics/actions/workflows/ios.yml)
[![Latest release](https://img.shields.io/github/v/release/SHZunknown11/aod-lyrics)](https://github.com/SHZunknown11/aod-lyrics/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/SHZunknown11/aod-lyrics/total)](https://github.com/SHZunknown11/aod-lyrics/releases)

Synced lyrics for the song playing in **YouTube Music** or **Spotify**, shown on a battery-friendly
lock-screen page that takes over when the screen turns off.

Android 8.0 or newer, any brand · Kotlin · no third-party libraries · tested on an Oppo Reno 12 Pro (ColorOS 16 / Android 16)

## Download

**iPhone:** download `AodLyrics-iOS-unsigned.ipa` from the
[latest release](https://github.com/SHZunknown11/aod-lyrics/releases/latest) and install it with
Sideloadly or AltStore. See [ios/README.md](ios/README.md) (YouTube Music, Spotify and Apple Music).

**Android:**

**[Download AodLyrics.apk](https://github.com/SHZunknown11/aod-lyrics/releases/latest/download/AodLyrics.apk)**
(always the latest version) or scan this with your phone's camera:

<img src="docs/download-qr.png" alt="QR code linking to the latest AodLyrics.apk" width="160">

1. Open the downloaded file. If the phone asks, allow your browser or Files app to
   **install unknown apps** (Android asks once).

   **If Google Play Protect says "App blocked to protect your device":** this is expected. Play
   Protect warns about every app installed from outside the Play Store that can read
   notifications, and AOD Lyrics needs notification access to see which song is playing. To
   install: tap **More details → Install anyway** if it's offered. If not, open the **Play Store**
   → your profile picture → **Play Protect** → ⚙️ → turn off **Scan apps with Play Protect**,
   install the APK, then turn it back on.
2. Open **AOD Lyrics**, go to **Settings → Setup** and tap each button until it shows ✅:
   notifications, notification access, battery not optimised, showing over the lock screen.
   The Setup card also says what your phone's brand needs to keep it running.
3. Play a song in YouTube Music or Spotify and lock the phone.

New versions install over the old one; your settings and saved lyrics stay. Older versions are
on the [Releases](https://github.com/SHZunknown11/aod-lyrics/releases) page.

Works on every brand for the lyrics page and directions. The extra lyric line in the phone's own
always-on display needs an AOD that shows what's playing (tested on OPPO/OnePlus/realme ColorOS).

## Features

- Follows YouTube Music and Spotify automatically (song, position, pause, seek) through Android's media sessions.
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

Everything is managed from the admin dashboard of the developer's server (`backend/`, a
Cloudflare Worker with a Neon Postgres database). See [`backend/README.md`](backend/README.md).

- **Terms & Privacy:** shown before first use; "Agree and continue" unlocks after reading to the
  end. Accepted once per terms version, kept across updates and backups.
- **Remote settings:** feature switches, branding, notices, maintenance mode, minimum supported
  version, server addresses and sync timing. Published from the dashboard as a signed file
  (ECDSA P-256); the app rejects anything whose signature doesn't match the key built into it,
  and never accepts an older version than it has.
- **Updates:** add a release in the dashboard, then roll it out to a percentage of phones, raise it
  to 100 %, or pull it back. A release can be marked required. People install it themselves, and
  Android only accepts it if it's signed with the same key.
- **Diagnostics:** required to use the app (agreed on the terms screen). Crash reports and feature
  use, cleaned of anything personal on the phone and again on the server, buffered offline and sent
  in batches by Android's job scheduler.
- **Location:** only if you allow it. It draws the roads on the directions map, and the phone's
  precise position is sent to the developer's server while you're using the app, at most once every
  nine hours (only the latest position is kept). Without the permission everything else still works.
  The full list of what the server receives is in the terms (`Terms.kt`).
- **Deleting your data:** Settings → "Request deletion of my data" files a request that an owner
  approves in the dashboard.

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
| `TermsActivity.kt`, `Terms.kt` | Terms of Use and Privacy Policy screen and text |
| `Api.kt` | The developer's server: register, signed settings, updates, consent, reports |
| `RemoteConfig.kt` | Verifies and reads the signed settings |
| `SyncJob.kt` | Background sync on Android's job scheduler (network, back-off, survives reboots) |
| `Telemetry.kt` | Optional diagnostics: redaction, offline buffer, crash reports |
| `AodViews.kt` | Picks a colour from the album art for the notification |
| `Displays.kt` | The AOD line (second player + silent audio) and the notification fallback |
| `NavState.kt`, `NavViews.kt` | Google Maps directions: reader, Show prompt, Quick Settings tile |
| `MainActivity.kt` | Lyrics and Settings screens |
| `DebugReceiver.kt` | USB-only test hook (DUMP permission) |

## Build and run (Windows)

1. Connect the phone with USB debugging on.
2. Double-click **`Build and install.bat`**. The first run downloads Java 17, the Android SDK
   tools and Gradle (~1 GB) into `%LOCALAPPDATA%\AodLyricsTools`, then builds, installs and opens the app.
3. On the phone, open **Settings** in the app and follow the setup steps on the first screen.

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

## Google Play

`Build and install.bat` also makes `AodLyrics-PlayStore.aab`, the file to upload. See
[store/how-to-publish.md](store/how-to-publish.md). It's the same app without the things Google Play
doesn't allow (the `play` flavor in `app/build.gradle.kts`).

## Notes

- Lyrics are fetched at runtime and never stored in this repository. They are copyrighted:
  check licensing before distributing the app.
- The YouTube Music lyrics fallback uses an unofficial API against YouTube's terms. It's off by
  default, and the Play Store version doesn't have it.
