# UniRemote

Universal Wi-Fi and infrared remote control for TVs and home appliances.
By Jay Amiel Ajoc — [fb@geeameal.com](mailto:fb@geeameal.com).

## Development status
**v0.1.9 appliance selection and Samsung AC preview.** Devant 43A3FS IR confirmed by the developer on physical hardware. Samsung AC commands require verification.
- Native Android UI (Kotlin + Jetpack Compose)
- Android TV Remote v2: TV-displayed PIN pairing, per-install TLS-compatible Android Keystore identity, TLS 1.2 compatibility retry, pinned certificate for remote TLS, saved pairing and manual reconnect
- Remote buttons for navigation, Home, Back, menu, playback, channels, power and volume where advertised
- Automatic foreground Wi-Fi discovery using mDNS and SSDP; advertised services classified and merged by address
- Local-only HTTPS UPnP device description reads from the advertising IP, no redirect following
- Explicit TV selection, including discovered devices without a supported remote protocol
- Rename discovered TVs with a local custom name; restore the detected name at any time. Names use advertised stable UUIDs when available, otherwise the current IP address (which can be reassigned). Labels do not change TV settings or verify identity.
- Selected-TV report with SSDP descriptor URLs and a read-only VIDAA service diagnostic
- Rescan and optional copyable scan report; no automatic upload
- Appliance → brand → model/profile infrared setup, including a Samsung 112/168-bit state-based AC profile
- Infrared TV remote: one-tap 38 kHz NEC transmission, captured Devant/Hisense candidate profiles, test-and-save, multiple saved names, rename/remove, and local offline controls on compatible phones
- Signed mandatory GitHub update policy with offline cache and rollback checks
- Separate development application ID and signed production build
- CI permanently signed preview APK, versioned prereleases, and verified in-app preview updates
- Opt-in production release automation

Planned: confirm Android/Google TV compatibility on hardware, legitimate Devant VIDAA pairing,
more IR brand/model profiles, saved Wi-Fi devices and additional platforms.

## Infrared TV remote testing
On a phone with an IR emitter, select **Add appliance** → TV → brand → model/profile,
point the top of the phone toward the television, and tap **Test volume +** or **Test power**.
Save the remote only after the TV visibly responds. Saved IR remotes work independently
of Wi-Fi discovery and can be renamed or removed. Extra buttons may differ between models.
No signal is transmitted until a user presses a test or remote key. See [IR-SOURCES.md](IR-SOURCES.md)
for source provenance, license, and compatibility limits. For Samsung AC, select Air conditioner → Samsung → Standard Samsung AC / model unknown (or a listed model). Keep the AC on, choose a different test temperature, and confirm a beep or displayed temperature change before saving. Adjust requested settings and use the send button, or the explicit extended power commands. IR does not read the actual appliance state; no special features or timers are implemented. See IR-SOURCES.md for references. Existing saved TV remotes retain their profile IDs.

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

## Android TV remote testing
Select an Android TV Remote v2 advertisement, or explicitly try pairing a Google Cast
candidate. Cast-only devices may not have Android TV Remote Service. UniRemote connects
only to the selected private IPv4 address on the attached Wi-Fi/Ethernet network and
only the standard pairing and remote ports. The initial pairing certificate is
provisional until the TV-displayed code is verified and the TV acknowledges it.
Remote sessions then require the pinned certificate. The app does not store the PIN
or copy a vendor private credential. Closing/backgrounding the app disconnects the
session. Reconnect from the device list without re-entering the PIN when the IP and
certificate match; after a TV identity change, deliberately forget and re-pair.
VIDAA Wi-Fi remote commands remain unimplemented; the app does not impersonate the
vendor application or embed its credentials. Select a discovered TV and use Check
VIDAA / Devant Wi-Fi for a read-only connection diagnostic; the diagnostic deliberately
stops TLS before establishing trust, and never sends MQTT commands or credentials.

Protocol references: [androidtvremote2](https://github.com/tronikos/androidtvremote2)
(Apache-2.0) and [Google Polo pairing protocol](https://android.googlesource.com/platform/external/google-tv-pairing-protocol/).
Original Kotlin implementation of the required protocol fields, not a copy of the mobile app.

## Build
Open the project in Android Studio with JDK 17 and Android SDK 35. Use Gradle 8.9
(`gradle wrapper --gradle-version 8.9` if you have Gradle installed; otherwise
select an installed Gradle 8.9 distribution in Android Studio). The CI workflow
also builds a permanently signed debug preview for download under Actions artifacts
and publishes a versioned development prerelease once signing is configured. In-app
preview updates are available starting with v0.1.6 (see [RELEASE.md](RELEASE.md)).

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

The debug APK has a distinct application ID and is not a public release.
Before distributing production builds, configure your permanent signing keys
and follow [RELEASE.md](RELEASE.md). Never use development signing for releases.

MIT License — see LICENSE.
