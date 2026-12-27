# UniRemote

Universal Wi-Fi and infrared remote control for TVs and home appliances.
By Jay Amiel Ajoc — [fb@geeameal.com](mailto:fb@geeameal.com).

## Development status
**v0.1.1 discovery / development preview.** Not yet a functional TV or aircon remote.
- Native Android UI (Kotlin + Jetpack Compose)
- Automatic foreground Wi-Fi discovery using mDNS and SSDP; advertised services classified and merged by address
- Local-only HTTPS UPnP device description reads from the advertising IP, no redirect following
- Rescan and optional copyable scan report; no automatic upload
- Detects compatible phone infrared hardware
- Signed mandatory GitHub update policy with offline cache and rollback checks
- Separate development application ID and signed production build
- CI debug APK and opt-in release automation

Planned: TCL Android/Google TV pairing, Devant VIDAA pairing,
IR profiles for TVs and air conditioners, saved devices and additional platforms.

## Discovery testing
Connect the phone and awake TVs to the same network; the phone may be connected by Wi-Fi
while TVs use Ethernet. Open the debug build and let it scan, or tap Scan again.
A Google Cast or UPnP advertisement alone does not indicate remote-control support.
Vendor/platform clues are labeled as possible matches. Not every TV advertises a
compatible discovery protocol; isolation, guest networks, multicast filtering, VPNs,
standby, or unsupported firmware can prevent discovery. No unicast subnet sweep is used.
The scan report includes local IP addresses only if the user elects to copy it.
Cleartext HTTP remains disabled. TVs that advertise only HTTP descriptors may appear by IP address,
with the advertised service type as evidence, or may not be classifiable. HTTPS device description
reads are limited to the on-link advertising IP and do not follow redirects. Updates remain HTTPS.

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
