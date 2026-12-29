# Night Lock Player

An Android player for all-night listening with wireless earphones. While it plays, it ignores
earphone taps (pause, skip, volume) and keeps the volume you chose, with the screen off.

- Eight built-in looping binaural and isochronic sounds, generated in code, or your own files
- Left and right earbud check
- Portrait and landscape layouts

For relaxation only, not medical treatment.

## Editions

| | Free (`com.nightlock.player.free`) | Full (`com.nightlock.player`) |
|---|---|---|
| Banner ad | Below the player, or to its left in landscape | None |
| Pressing Start | Watch one ad for 12 hours of play, or play 45 minutes without it | Plays |
| Remove ads | In-app purchase `full_version` | Not needed |
| Internet permission | Yes | No |

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    ./gradlew :app:assembleFreeDebug :app:assembleFullDebug

Debug builds always show Google's test ads. A free release build needs real AdMob IDs in
`gradle.properties` (or `~/.gradle/gradle.properties`) and refuses to build without them:

    admobAppId=ca-app-pub-...~...
    admobBannerId=ca-app-pub-.../...
    admobRewardedId=ca-app-pub-.../...
