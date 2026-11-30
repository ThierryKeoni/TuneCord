# TuneCord for Android & Chromebook

Kotlin app + a small C++ bridge to Discord's Social SDK (1.10+), using
"Rich Presence without authentication": the Discord Android app must be installed
and signed in on the same device.

- `MediaListenerService` reads "now playing" from music apps (needs Notification access).
- `PresenceManager` builds the activity (same rules as the desktop app) and rate-limits it.
- `CoverLookup` finds a matching https album cover (Deezer + iTunes).
- `SdkHost` gives the SDK a background context so it keeps working when the screen is closed.
- `cpp/tunecord_bridge.cpp` calls the SDK.

Build: put `discord_partner_sdk.aar` in `app/libs` (CI downloads it from the
`DISCORD_SDK_URL` secret), then `gradle assembleRelease`.

Installing on a Chromebook: see the main README ("Android & Chromebook").
