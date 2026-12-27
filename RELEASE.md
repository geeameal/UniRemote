# Release safety and mandatory updates

## Development preview
CI runs tests and builds an APK with package `com.geeameal.uniremote.dev`.
It cannot replace the production APK. The app displays that it is a development
preview; production update enforcement is disabled.

Starting with v0.1.4, CI distributes previews only when signed with the permanent,
separate **development** keystore. It verifies the signer SHA-256 against the
repository variable and refuses to upload an APK if secrets are missing or the
signer has changed. Local developer builds may still use the default Android debug
key but cannot replace the distributed preview.

### Android phone (Termux)
You can configure signing entirely on your own Android phone, without a laptop.
Install Termux from its [F-Droid listing](https://f-droid.org/en/packages/com.termux/).
In Termux, install the dependencies and authenticate the official GitHub CLI:
```sh
pkg update
pkg install gh openssl curl coreutils
gh auth login --hostname github.com --web --git-protocol https
```
Review [tools/setup-preview-signing.sh](tools/setup-preview-signing.sh), then:
```sh
curl -fsSL https://raw.githubusercontent.com/geeameal/UniRemote/main/tools/setup-preview-signing.sh -o setup-preview-signing.sh
bash setup-preview-signing.sh
```
Choose and remember a private password. The script generates (or reuses) an
encrypted PKCS12 key in `$HOME/UniRemoteSigning/uniremote-dev.p12`, stores the
encrypted Actions secrets and public certificate fingerprint, and requests a CI
build. It will refuse to silently change an existing signing identity.

Before uninstalling Termux or resetting the phone, back up the encrypted key.
For example, grant storage access with `termux-setup-storage` and copy it to a
safe location (do not share it or its password):
```sh
cp -n "$HOME/UniRemoteSigning/uniremote-dev.p12" "$HOME/storage/downloads/uniremote-dev.p12"
```
Keep a secure backup away from the phone. The steps below about final uninstall,
future in-place updates and separate production signing apply equally to Android.
The CLI may store login credentials in the app's private storage when a system
credential store is unavailable; use `gh auth logout` after the setup if you do not
need the CLI session remaining on the phone.

### Windows PC (Java JDK 17 and GitHub CLI required)
1. Sign in with `gh auth login` as the repository owner.
2. Download and review [tools/setup-preview-signing.ps1](tools/setup-preview-signing.ps1).
   Run it in PowerShell. It creates an encrypted PKCS12 keystore in your user profile
   (or reuses the existing one) and prompts for its password without echoing it.
3. Back up the keystore and remember its password securely. The script sets
   `UNIREMOTE_DEV_KEYSTORE_BASE64` and `UNIREMOTE_DEV_KEYSTORE_PASSWORD` as encrypted
   Actions secrets, plus `UNIREMOTE_DEV_CERT_SHA256` as a public certificate
   fingerprint variable. Never share the keystore or password, and do not rotate
   these credentials just to build a new version.
4. In GitHub Actions, open Android CI and run the workflow on main. Download
   the artifact with the signed APK and certificate report.
5. Existing v0.1.3-dev and earlier builds with temporary signing keys will need a
   final uninstall before installing the new permanently signed preview. After that,
   keep the same application ID, signing key and strictly increasing versionCode
   for in-place upgrades. Production remains a separate install with its own key.

### In-app development updates (v0.1.6+)
A successfully verified main-branch preview is published as a versioned GitHub
prerelease tagged `dev-v<versionName>-b<versionCode>`. It contains the permanently
signed `UniRemote-dev.apk` and a small `preview-update.json` with its size, checksum,
package and build version. The workflow never overwrites a published version and
never marks a preview as the latest stable release. Increase both version fields
for each preview intended for distribution.

The preview app checks for newer development prereleases, not stable releases.
It downloads the APK only from the official repository and HTTPS GitHub asset
hosts, verifies the size, SHA-256, package, version and installed signing identity,
and opens Android's installer for user confirmation. Android may require the user
to allow this app to install packages once. The app does not silently install
or uninstall anything. Preview updates are optional; production enforcement below
is unchanged. In-app update installation requires v0.1.6 or later, so install that
first signed preview manually as an upgrade from v0.1.4/v0.1.5.

## Before the first public release
Generate and store two permanent, separate signing identities locally. Do not paste
private keys into chat, commit them, or share passwords publicly.

1. Install OpenSSL and Java JDK. In a private folder outside the repository:
   ```sh
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out update-private.pem
   openssl pkey -in update-private.pem -pubout -outform DER | openssl base64 -A
   keytool -genkeypair -v -keystore uniremote.jks -alias uniremote -keyalg RSA -keysize 3072 -validity 10000
   ```
2. Save only the public base64 output from OpenSSL as
   `signing/update-public-key.txt`. Commit that public key to main. Back up both
   private files and passwords securely. Losing the APK signing identity can prevent
   in-place updates; losing the manifest signing identity can strand older installs.
3. In GitHub Settings → Secrets and variables → Actions → New repository secret,
   configure these five secrets:
   - `UNIREMOTE_KEYSTORE_BASE64`: base64 encoding of the binary JKS file.
   - `UNIREMOTE_KEYSTORE_PASSWORD`: JKS password.
   - `UNIREMOTE_KEY_ALIAS`: signing alias (e.g. uniremote).
   - `UNIREMOTE_KEY_PASSWORD`: signing key password.
   - `UNIREMOTE_UPDATE_PRIVATE_KEY_BASE64`: base64 encoding of the private PEM file.
   For each binary/text file, PowerShell can generate base64 locally:
   `[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path 'uniremote.jks').Path))`
   Use the same expression with `update-private.pem` for the update key secret.
4. Verify the debug build and test the actual remote functions on supported TVs before
   public distribution. A release must be signed and a verified policy must exist.

## Future mandatory release
1. Increase BOTH `versionCode` (integer must strictly increase) and `versionName`
   (e.g. 0.2.0) in `version.properties`. Commit, test and review.
2. From Actions → Publish signed GitHub release, select main, type PUBLISH, then run.
3. The workflow builds the signed APK, verifies its signing certificate, checks the
   previous signed manifest and signs a new policy. It uploads a draft release and
   publishes it only after the assets are present. The newest stable release should
   always contain `update-github.json` and a matching `UniRemote.apk`.
4. Confirm latest release assets and test an upgrade from the previous signed APK.
   All older production builds that verify the newer policy will block the app
   until an updated APK is installed. Users follow the official GitHub release link
   and authorize the Android install. Android verifies the app's signer and
   rejects ordinary downgrades. The signed policy contains the APK SHA-256 for
   external verification; it is not an in-app byte-by-byte download verifier.
5. Never publish a stable release manually without the signed policy and APK.
   Do not overwrite prior release manifests or downgrade the latest release.
   To fix a bad release, publish a new build with a higher version code.

## Offline and distribution limits
- Production requires one verified policy on first launch. Every foreground entry
  and every five minutes while active checks the latest policy. With no internet,
  the last locally verified policy is used. A previously discovered required
  update remains blocking offline, but an offline device cannot learn a new update.
- A production install that clears its data must obtain a signed policy again.
  Local policy history prevents replay on that install; this is not tamper-proof
  against a user modifying the app or device. No silent installation is attempted.
- The current build is for GitHub APK distribution only. Google Play distribution
  must have a separate Play-compliant build using the official in-app update
  mechanism, and a signing identity plan before publishing. Do not upload the
  GitHub updater build to Play.
