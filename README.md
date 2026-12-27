# XiaoGuo Lite (小果)

A small phone + Android TV player, `com.xiaoguo.lite`. One APK for both. No account and no sign-in.
Show data and video still come from the same public services the original app used.

## Build

JDK 17 and Android SDK 36, then: `./gradlew :app:assembleRelease`
Install `app/build/outputs/apk/release/app-release.apk` on the phone and on the TV.

## What it does

- Phone: Popular (All / Live action / Animation / AI), Search, Library, Settings.
- TV: Watch (continue watching + Popular), Search, Library, Settings.
- Player: swipe (TV: up/down) between episodes, auto-play next, episode grid, scrolling comments
  (switch in Settings; on TV also in the player),
  and a rotate-to-full-screen button on phones.
- Send to TV: open the app on the TV, then tap "Send to TV" in the phone player. Same Wi-Fi.
  There is no pairing code, so anyone on that Wi-Fi can send a show while the TV app is open.
- History and follows are stored per device and are not synchronised.

## Licence

GPL-3.0, derived from OOIUa/hongguo-android. See LICENSE and THIRD_PARTY_NOTICES.md.
If you distribute the APK, you must provide the source as well.
