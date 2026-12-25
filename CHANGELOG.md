# Changelog

All notable changes to AOD Lyrics. Versions follow [Semantic Versioning](https://semver.org):
`MAJOR.MINOR.PATCH`. The version lives in `version.properties`.

## [1.1.2] and iPhone 1.1.2 - 2026-12-25
### Removed
- Your location is no longer collected or sent to the developer. The server throws away what older
  versions still send, and the dashboard doesn't show it any more.
- The location question at the first start. Android asks only when you turn on directions, whose map
  is drawn on the phone; the iPhone app doesn't use location at all.
### Changed
- The Terms & Privacy say so (Android version 6, iPhone version 3), so they're shown once more.

## iPhone 1.1.1 - 2026-12-24
### Fixed
- An ad or a slow next song while the iPhone was locked removed the lyrics from the lock screen until
  the app was opened again.
- After opening YouTube Music once, lock-screen lyrics stopped moving for Spotify and Apple Music.
- YouTube Music could find, and save, the wrong lyrics while it was changing songs.
- The page jumped to "Where do you listen?" between two YouTube Music songs.

## [1.1.1] - 2026-12-24
### Fixed
- With two music apps open, the lyrics could stay on the paused one, or on an app with no song, when
  the other started playing.
### Added
- Tested on Android 14 and 17 as well as 9 and 16.

## [1.1.0] - 2026-12-24
### Added
- A Play Store version (`play`), next to the GitHub one. It targets Android 16 and leaves out what
  Google Play doesn't allow: updating itself, sending the location to the developer, the unofficial
  YouTube lyrics option and the permissions for the battery question and the phone's own AOD.
- Guided setup: one step at a time, in plain words, straight to the right Android setting.
- `store/`: the Play Store listing, pictures, answers to Google's forms and how to publish.
- Tests that run the app on Android 9 and 16 emulators (`tools/screens.py`).
### Fixed
- The lock-screen page never opened on Android 16 phones that bundle notifications (Pixel and
  others), because Android had silenced the notification that opens it.
- The page closed at once on phones without a lock screen, and on older Android versions.
- Opening the app with nothing playing often showed an empty page.
- Opening the app in the middle of a song didn't scroll to the current line.
### Changed
- Settings are grouped by what they're for, buttons are bigger, and lines change smoothly.
- The app now opens on the lyrics, not on Settings.

## iPhone 1.1.0 - 2026-12-24
### Added
- YouTube Music: its website plays inside the app and the lyrics follow it.
- Spotify: sign in once and it lasts about 6 months (it was about an hour). It also follows Spotify
  on your other devices, and there's a step-by-step setup.
### Fixed
- With no internet the app said "No lyrics found" and gave up. It now says so and tries again.
- "Allow Apple Music" did nothing after it had been refused once. It now opens iPhone's Settings.
- Lock-screen lyrics froze after a phone call.
- Lyrics stayed on the last line for ever when the player stopped answering.
- Different Apple Music songs could share the same lyrics.
- Settings opened dimmed, and the page didn't dim again after coming back to the app.
- The timing number in Settings didn't change while paused.
- More songs are found when the artist is written differently.

## iPhone 1.0.2 - 2026-12-23
### Fixed
- "Earlier" and "Later" under "Timing for this song" did the opposite of what they say.
- Lock-screen lyrics that iOS had marked as old could stop updating instead of carrying on.
### Added
- Tests that run the iPhone app in the simulator: terms, lyrics, timing, pause, settings and the
  lock screen (`ios/UITests`; Actions > iOS > Run workflow > test).

## [1.0.8] - 2026-12-23
### Fixed
- Some songs jumped to the last line early on and stayed there, because the LRCLIB entry had all its
  lines squeezed into a few seconds. Entries with impossible timings are now skipped for the next
  good one, or shown with approximate timing if there is none. Bad copies already saved on the
  phone are fetched again; lyrics you synced yourself and timing offsets are left alone.
- iPhone app (1.0.1): the same fix. If every version is broken it shows the lyrics as plain text.

## [1.0.7] - 2026-12-11
### Added
- iPhone app (iOS 17+, `ios/`): Spotify and Apple Music, lyrics page, lock screen / always-on
  display / Dynamic Island via a Live Activity, same terms, server and dashboard. Unsigned IPA on
  every release (install with Sideloadly or AltStore). YouTube Music can't be supported on iPhone.
### Changed
- "Close the lyrics page when the phone lies still" (was "Hand back to the phone's own AOD").
- Dashboard shows iPhones' iOS versions correctly.

## [1.0.6] - 2026-12-11
### Fixed
- The lyrics page switched off after about 10 seconds and only came back after pressing power
  twice. On some phones (ColorOS) the lock screen's own timeout overrode the page's keep-screen-on
  flag; the page now holds a screen wake lock while it's up. The power button still turns it off.
### Added
- Turns the phone's own AOD off while music plays and puts it back 30 seconds after the music
  stops, so the two never overlap. Needs a one-time USB grant (WRITE_SECURE_SETTINGS); switch in
  Settings. Left alone when the AOD lyric line is on.
- Spotify: the app now follows Spotify as well as YouTube Music.

## [1.0.5] - 2026-12-07
### Added
- Precise location (optional, needs the location permission): a fresh high-accuracy fix (satellite,
  Wi-Fi, cell) is taken while an app screen is on — when you open the app or when the lyrics page is
  showing — at most once every 9 hours, and sent to the server (latitude, longitude, accuracy,
  altitude, heading, speed, time, source). Only the latest is kept. Never taken purely in the
  background or while the screen is off, so no "all the time" location permission is needed.
- Terms & Privacy version 5 discloses this; everyone accepts again.
### Changed
- Precise location replaces the IP-based location (IP address and provider are still recorded).

## [1.0.2] - 2026-12-07
### Added
- Install details for the developer: IP address, approximate location and provider from the IP
  (Cloudflare), kernel, build, security patch, chip, memory, storage, screen, battery, carrier, uptime and
  permissions. Refreshed daily. Dashboard install list shows them; click a row for everything.
### Changed
- Terms & Privacy version 2 discloses the above; everyone is asked to accept it again.

## [1.0.1] - 2026-12-07
### Changed
- Connected to the live server (aodlyrics-backend.mochi-kitchen.workers.dev): phones register, receive
  the signed settings, send feedback and crash reports, and get update notices.
- Settings are fetched again on the next sync if none had been published yet.

## [1.0.0] - 2026-12-06
### Added
- Terms of Use and Privacy Policy before first use: the full text, "Agree and continue" once read to
  the end, an optional diagnostics switch, and the notification permission asked right after. Asked
  once per terms version; kept across updates and backups. Readable any time from Settings.
- Developer server and admin dashboard (`backend/`, Cloudflare Worker + Neon Postgres): installs,
  health, crash reports, versions, feature flags, branding, notices, maintenance mode, minimum
  version, signed settings publishing with rollback, staged update rollouts, admin roles and an
  audit log, automatic data retention.
- Signed remote settings: the app only accepts settings signed by the developer's key, and never an
  older version than it has.
- Background sync on Android's job scheduler: waits for a network, retries with back-off, survives
  restarts. Diagnostics are cleaned of anything personal and buffered offline.
- Settings → Privacy: read the terms, "Request deletion of my data" (reviewed and carried out by the developer), install number.
- Server addresses for lyrics and maps can be changed from the dashboard (https only).
### Changed
- Updates are offered per phone by the server (staged rollouts, required updates).
- Backups no longer carry the install number, so a restored phone registers as itself.
- Plain HTTP is blocked for the whole app.
### Removed
- The old `config.json` settings file and the Telegram report forwarder (`server/`).

## [0.9.3] - 2026-12-06
### Added
- In-app updates: when a newer version is published, the app shows an "Update available" card that
  opens the download; you tap Install. Lets the developer ship small updates without an app store.
- Remote settings file (config.json in the repo): change a shown notice, the latest-version number,
  or feature switches without building a new app. Phones pick it up within a day.
- Opt-in diagnostics: anonymous problem reports (app version, phone model, Android version, language
  and country, timezone, and the app's own error log) sent to the developer, asked once on first
  launch and toggleable in Settings. A crash is reported by itself on the next launch; "Report a
  problem" sends one any time. No GPS location, no accounts, nothing that identifies the person.
- A Cloudflare Worker (in server/) that forwards reports to the developer on Telegram, with a
  one-time setup guide.

## [0.9.1] - 2026-12-06
### Added
- Download link that always gives the newest version, with a QR code, in the README.
- Releases are signed with one permanent key, so new versions install over old ones.
- Setup card: advice for your phone's brand on keeping the app running (OPPO, OnePlus, realme,
  Xiaomi, Samsung, vivo, Huawei/Honor) and a link to dontkillmyapp.com for the rest.

### Changed
- Runs on Android 8.0 and newer (was 10): fallbacks for showing over the lock screen, waking the
  screen, font weights, notification-access check, Google Maps' turn arrow and location updates.
- Setup wording: "Showing over the lock screen" (needed on Android 14+ for the lyrics page).
- The short lyric line in the phone's own AOD is described as tested on ColorOS.

## [0.9.0] - 2026-12-06
### Added
- Directions on the lyrics page while Google Maps navigates: the top half shows the next turn
  (Google Maps' own arrow, distance and instruction) over a tilted, driver's-eye road map drawn
  only as edges on black; lyrics move to the bottom half. Without music the map fills the page.
- The map: your road in white edges with a thin route line down the middle that curves into
  the next turn with an arrowhead; other main roads in grey, small lanes faint, driveways and
  parking lanes left out. Street and place names written along the roads. Your position as an
  outlined arrow in a circle, and a speedometer.
- Road data comes from OpenStreetMap, about once per 300 m of new ground, and up to 30 areas
  are kept on the phone so familiar roads need no network. Location is the one Google Maps
  already gets (passive), so the map never turns on GPS by itself.
- Allow location in Settings > Directions (only needed for the map).

### Changed
- Installed builds are now optimized release builds (smaller, faster, less battery).
- The map is drawn into its own layer and only when you have moved a few metres or turned;
  roads are pre-shaped once per download and only the part in view is drawn.
- "No lyrics found" now replaces "Finding lyrics..." on the page instead of staying stuck.

## [0.8.0] - 2026-12-05
### Changed
- The full lyrics page is your always-on display again: it appears whenever the screen turns
  off while music plays (black screen, dimmed to the room, redrawn only when the line changes).
  Existing installs are switched to this once.
- The short lyric line in the phone's own AOD is now off by default (it only fits about 25
  letters and adds a second player card). It can still be turned on in Settings.
- Settings: "When to show the lyrics page" comes first, with "Always on" at the top.

## [0.7.0] - 2026-12-05
### Added
- **Lyrics in the phone's real always-on display.** The app gives the system a second player
  whose "song title" is the current lyric line and keeps it the active player with inaudible
  silence (no audio focus taken, the music keeps playing). On ColorOS the AOD then shows the
  lyric line at the AOD's own low power. Long lines are cut into ~24-character pieces timed
  across the line. On by default.
- **Google Maps directions in the AOD** while navigating ("200 m  Turn left onto ..."), read
  from Maps' navigation notification. Off by default; a "Show" button appears when a trip
  starts (this trip only, or Always), and there is an "AOD directions" Quick Settings tile.
  Directions also appear on the lyrics page.
- The lyrics page can be turned off entirely; default is now "when I wake the screen".

### Changed
- The old "notification / media card / fake AOD" choice is replaced by the AOD line switch
  plus the lyrics page setting.

## [0.6.0] - 2026-12-05
### Added
- "When to show the lyrics page": always on, or only when you wake the screen (the phone's
  own AOD stays up otherwise and the screen times out as usual; least battery).
- Hands back to the phone's own AOD when the phone lies still for 3 minutes (always-on mode).
- Sleep timer: stop showing lyrics 15 / 30 / 60 minutes after the phone was last unlocked.
- Screen brightness follows the room light: dimmer in the dark, readable in daylight.

### Changed
- The page wakes the screen only once when it appears, and closes the moment the screen
  goes off, so the power button always turns the screen off.
- After a dismissal (double-tap, swipe, pocket, lying still, sleep timer) the page stays away
  until the phone is used again instead of reopening each time the screen times out.
- Cheaper top/bottom fade and a shorter glide: ~2.6 redraws/s on average (was ~4.2), app
  processor use about halved in testing.
- A launch pop-up that didn't open the page is removed after 2.5 s.

## [0.5.0] - 2026-12-05
### Added
- Persian support: Persian lyrics align right and a Persian song mirrors the lyrics page to the right.
- Better matching for Persian songs: Persian/Arabic letter forms, diacritics, half-spaces and
  digits are normalised; searches try Persian-script and Latin (Finglish) spellings, title-only
  searches checked against the song length, and "Artist - Title" track names.
- Sync lyrics yourself: paste the lyrics, play the song and tap as each line starts. Saved on the
  phone, never overwritten by "Search again", and optionally shared on LRCLIB.
- Approximate timing when only plain lyrics exist (labelled on the lock screen; can be turned off).

### Changed
- Search results must match the title (or the artist and length) before they are used,
  so a different song with the same length is no longer picked.

## [0.4.0] - 2026-12-05
### Changed
- Lock-screen page redesigned to be plain: black background, white type, no album cover,
  no colour glow, no colour fill. Time and date top left, song bottom left.
- Lyrics are a left-aligned column. When the line changes the column glides up and the new
  line brightens (one 0.5 s full-frame-rate motion); between lines nothing is redrawn.
- Section titles in Settings use sentence case.

### Removed
- "Full effects" setting, karaoke fill, glow background, spinning cover, close hint.

## [0.3.0] - 2026-12-05
### Added
- **Battery saver** for the lock-screen lyrics, on by default: still background glow, no
  spinning cover, colour fill updated 5×/s, short fade between lines. Measured on an Oppo
  Reno 12 Pro: ~7 redraws/s instead of ~60 (88% fewer).
- "Full effects" switch in Settings for the moving glow, spinning cover and smooth fill.
- App version shown at the bottom of Settings.
- GitHub Actions: every `v*` tag builds the APK and attaches it to a GitHub Release.

### Changed
- Lock-screen page asks for the display's lowest refresh rate.
- The lock-screen notification is not updated while the lyrics page covers it.

## [0.2.0] - 2026-12-05
### Added
- Redesigned lock-screen lyrics page: thin clock, date, battery, personal note, round album
  cover with a ring and glow in the song's colour, previous / current / next line.
- Karaoke-style fill: the current line fills with colour as it is sung, with a soft edge.
- Double-tap or swipe up to close; closes on unlock, when pocketed (proximity sensor) and
  20 s after the music pauses.
- Main screen: album cover, progress bar; lyrics list no longer jumps back while you scroll.
- Settings: note, text size, preview button.
- USB-only debug hook (`dev.aodlyrics.DEBUG`, protected by the DUMP permission) and
  "repeat one" support for testing.

### Fixed
- Lyrics notification was hidden on the Android 16 / ColorOS lock screen (low importance
  counts as silent).
- Lyrics page appeared ~1 s after the phone's own AOD; it now takes over immediately.
- Hard edge and glow boxes in the colour fill; colour bleeding between wrapped lines.
- Album cover ring stretched into an oval.

## [0.1.0] - 2026-12-05
### Added
- First working version: follows YouTube Music, finds synced lyrics on LRCLIB (cached on the
  phone), keeps the current line in time with no polling.
- Three lock-screen methods: notification, media card, fake AOD.
- Title cleaning for video-style YouTube titles; per-song timing nudge.
- Optional, unofficial YouTube Music lyrics fallback (off by default, personal use only).

[0.7.0]: ../../releases/tag/v0.7.0
[0.6.0]: ../../releases/tag/v0.6.0
[0.5.0]: ../../releases/tag/v0.5.0
[0.4.0]: ../../releases/tag/v0.4.0
[0.3.0]: ../../releases/tag/v0.3.0
