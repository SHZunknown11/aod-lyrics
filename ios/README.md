# AOD Lyrics for iPhone

Synced lyrics for the song playing in **YouTube Music**, **Spotify** or **Apple Music**, full-screen in the app and on
the lock screen, always-on display and Dynamic Island (as a Live Activity). Built for iOS 17 and
later; designed on the iPhone 17 Pro Max.

## What's different from Android

iPhones don't let apps draw over the lock screen or read other apps' notifications, so:

- **Lock screen / always-on display:** a Live Activity with the current line and the next one.
- **YouTube Music** plays inside the app: iOS gives apps no way to see what the YouTube Music *app*
  is playing, so AOD Lyrics opens the music.youtube.com website itself and follows that. Ads, sign-in
  and Premium work as they do in Safari; without Premium, YouTube may stop when the phone locks.
- **Spotify** works through Spotify's Web API (needs a free Client ID and Spotify Premium, below).
- **Apple Music** works through the Music app's player (asks for library access once).
- To keep the lock-screen lyrics moving while the phone is locked, the app stays running by
  playing silence mixed with your music (Settings → "Keep them moving while the iPhone is locked").

The same Terms & Privacy (with the required feedback and crash-report box), server, dashboard,
deletion requests and location (while the app is open, at most every 9 hours) as Android.

## Spotify setup (once)

The app walks you through it (Settings → Set up Spotify):

1. Go to <https://developer.spotify.com/dashboard>, sign in with a **Premium** account and create an
   app. Under APIs, tick Web API.
2. Redirect URI: `aodlyrics://spotify-callback`.
3. Paste the **Client ID** into AOD Lyrics and tap **Connect Spotify**. You sign in on Spotify's own
   page, about once every 6 months.

Spotify allows up to 5 people per Client ID: add their Spotify emails under **User Management**.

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
| `AodLyrics/MusicSources.swift` | Spotify and Apple Music |
| `AodLyrics/SpotifyAPI.swift` | Spotify sign-in and "what's playing" |
| `AodLyrics/YouTubeMusic.swift` | The YouTube Music page and reading its song |
| `AodLyrics/Lrclib.swift`, `Lyrics.swift` | LRCLIB lookup, LRC parsing, title cleaning, cache |
| `AodLyrics/Server.swift` | Developer server, location, background keep-alive, Live Activity |
| `AodLyricsWidget/LyricsLiveActivity.swift` | Lock screen, always-on display, Dynamic Island |

## Tests in the simulator
Actions > iOS > Run workflow, tick **test**. It runs the app in an iPhone 17 Pro Max simulator with a
pretend player (`AodLyrics/Demo.swift`, debug builds only, sends nothing to the server) and uploads the
screenshots. On a Mac: `xcodegen generate`, then `xcodebuild test -scheme AodLyrics`. Real Spotify and
Apple Music playback can only be tried on a real iPhone.
