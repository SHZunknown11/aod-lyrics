# AOD Lyrics for iPhone

Synced lyrics for the song playing in **Spotify** or **Apple Music**, full-screen in the app and on
the lock screen, always-on display and Dynamic Island (as a Live Activity). Built for iOS 17 and
later; designed on the iPhone 17 Pro Max.

## What's different from Android

iPhones don't let apps draw over the lock screen or read other apps' notifications, so:

- **Lock screen / always-on display:** a Live Activity with the current line and the next one.
- **Spotify** works through Spotify's own App Remote kit (needs a free Spotify Client ID, below).
- **Apple Music** works through the Music app's player (asks for library access once).
- **YouTube Music can't be supported**: iOS gives apps no way to see what it's playing.
- To keep the lock-screen lyrics moving while the phone is locked, the app stays running by
  playing silence mixed with your music (Settings → "Keep them moving while the iPhone is locked").

The same Terms & Privacy (with the required feedback and crash-report box), server, dashboard,
deletion requests and location (while the app is open, at most every 9 hours) as Android.

## Spotify setup (once)

1. Go to <https://developer.spotify.com/dashboard> and create an app (free).
2. Redirect URI: `aodlyrics://spotify-callback`. iOS bundle ID: `dev.aodlyrics`. API: iOS.
3. Copy the **Client ID** into AOD Lyrics → Settings → Spotify, start a song in Spotify and tap
   **Connect Spotify**.

While the Spotify app is in development mode, add each listener's Spotify email under
**User Management** in that dashboard.

## Install

There's no Mac needed. GitHub builds the app on every push: download
`AodLyrics-iOS-unsigned.ipa` from the latest release (or the iOS workflow's artifacts), then sign
and install it with **Sideloadly** (Windows/Mac) or **AltStore**, using your Apple ID:

- Free Apple ID: the app must be re-signed every 7 days (Sideloadly can do it automatically).
- Paid Apple Developer account: a year at a time.

In iPhone Settings → Privacy & Security, turn on **Developer Mode** the first time.

## Build it yourself (Mac)

```
brew install xcodegen
cd ios && xcodegen generate && open AodLyrics.xcodeproj
```

Pick your team under Signing for both targets (AodLyrics and AodLyricsWidget) and run.

| File | What it does |
|---|---|
| `AodLyrics/Views.swift` | App entry, terms screen, lyrics page, settings |
| `AodLyrics/LyricsModel.swift` | Follows the player, finds lyrics, times the lines, lock screen |
| `AodLyrics/MusicSources.swift` | Spotify (App Remote) and Apple Music |
| `AodLyrics/Lrclib.swift`, `Lyrics.swift` | LRCLIB lookup, LRC parsing, title cleaning, cache |
| `AodLyrics/Server.swift` | Developer server, location, background keep-alive, Live Activity |
| `AodLyricsWidget/LyricsLiveActivity.swift` | Lock screen, always-on display, Dynamic Island |

## Tests in the simulator
Actions > iOS > Run workflow, tick **test**. It runs the app in an iPhone 17 Pro Max simulator with a
pretend player (`AodLyrics/Demo.swift`, debug builds only, sends nothing to the server) and uploads the
screenshots. On a Mac: `xcodegen generate`, then `xcodebuild test -scheme AodLyrics`. Real Spotify and
Apple Music playback can only be tried on a real iPhone.
