# Release safety and mandatory updates

## Development preview
CI runs tests and builds an APK with package `com.geeameal.uniremote.dev`.
It cannot replace the production APK. No production key is needed. The app displays
that it is a development preview; production update enforcement is disabled.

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
