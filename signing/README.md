# Signing

No production keys are included. Before a public release you must pin your own RSA
update-verification public key in `update-public-key.txt` (single-line base64 DER
SubjectPublicKeyInfo). Keep the corresponding private key outside the repo and
use it only for signing update manifests. Android APK signing uses a separate
keystore; every release must use the same app-signing identity.

See `RELEASE.md` at repository root. Never commit private keys or keystores.
