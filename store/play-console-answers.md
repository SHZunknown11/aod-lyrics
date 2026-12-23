# Answers for Play Console's forms (App content)

These describe the Play Store version (`play` in app/build.gradle.kts). If the app starts collecting
something new, change them: wrong answers get apps removed.

## App access
All functionality is available without special access. Note for the reviewer:

> Agree to the terms (scroll to the end, tick the box), then allow notification access and
> notifications when the app asks. Play any song in YouTube Music or Spotify: its lyrics appear in the
> app. Lock the phone while it plays to see the full-screen lyrics page.

## Ads
No.

## Content rating
Category: All other app types. Answer No to everything (no violence, sexual content, user
communication, sharing of location with other users, or purchases). Lyrics come from a public
database and aren't filtered, so if a question asks about unfiltered online content, answer Yes.

## Target audience
13 and over. Not designed for children.

## Data safety

- Collects or shares data: **Yes**
- Encrypted in transit: **Yes**
- Can people ask for deletion: **Yes** (Settings > Request deletion of my data)

| Data type | Collected | Shared | Required | Why |
|---|---|---|---|---|
| Approximate location | Yes (from the IP address; the map area when directions are on) | No* | Optional for the map, otherwise required | App functionality, analytics |
| App interactions | Yes (which features are on) | No | Required | Analytics |
| Crash logs | Yes | No | Required | Analytics |
| Diagnostics | Yes (phone model, Android version, battery, memory, network operator) | No | Required | Analytics, app functionality |
| Device or other IDs | Yes (a random install number) | No | Required | App functionality, analytics |
| Other app activity | Yes (title and artist go to LRCLIB to find the lyrics) | No* | Required | App functionality |

\* Sent to a service only to do what the person asked for (find lyrics, draw the map), which Google
doesn't count as sharing. The developer never receives it.

Precise location: not collected. It stays on the phone.

## Permissions Google asks about

**Full-screen intent.** Not an alarm or calling app, so choose *Other* and don't ask for it to be
granted automatically:

> The app's main feature is a full-screen lyrics page that replaces the lock screen while music
> plays. The user turns this on in setup, can switch it off in Settings, and grants the permission
> themselves. It never shows ads and only opens while the user is playing music.

**Precise location** (if asked):

> Only used when the user turns on directions. The lyrics page draws the roads around them while
> Google Maps is navigating, which needs their exact position on the road. It is used while that page
> is on screen, stays on the phone and is never sent to us. The app works without it.

**Notification access** (if asked):

> Needed to read which song YouTube Music or Spotify is playing and its position, which is the only
> way to show lyrics in time. Notifications from other apps are ignored; nothing is stored or sent.

## Government, financial, health, news
No to all.
