# UniRemote

Universal Wi-Fi and infrared remote control for TVs and home appliances.
By Jay Amiel Ajoc — [fb@geeameal.com](mailto:fb@geeameal.com).

## Development status
**v0.1.0 foundation / development preview.** Not yet a functional TV or aircon remote.
- Native Android UI (Kotlin + Jetpack Compose)
- Detects compatible phone infrared hardware
- Signed mandatory GitHub update policy with offline cache and rollback checks
- Separate development application ID and signed production build
- CI debug APK and opt-in release automation

Planned: Wi-Fi discovery, TCL Android/Google TV pairing, Devant VIDAA pairing,
IR profiles for TVs and air conditioners, saved devices and additional platforms.

## Build
Open the project in Android Studio with JDK 17 and Android SDK 35. Use Gradle 8.9
(`gradle wrapper --gradle-version 8.9` if you have Gradle installed; otherwise
select an installed Gradle 8.9 distribution in Android Studio). The CI workflow
also builds a debug preview for download under Actions artifacts.

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

The debug APK has a distinct application ID and is not a public release.
Before distributing production builds, configure your permanent signing keys
and follow [RELEASE.md](RELEASE.md). Never use development signing for releases.

MIT License — see LICENSE.
