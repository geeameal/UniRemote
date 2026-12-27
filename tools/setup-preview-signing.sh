#!/usr/bin/env bash
# One-time permanent development signing, for Termux or Linux.
# Requires openssl, GitHub CLI (gh), and standard coreutils.
set -euo pipefail
umask 077
repo="geeameal/UniRemote"
folder="$HOME/UniRemoteSigning"
keyfile="$folder/uniremote-dev.p12"
for cmd in gh openssl sha256sum base64 mktemp; do
  command -v "$cmd" >/dev/null || { echo "Missing command: $cmd" >&2; exit 1; }
done

gh auth status --hostname github.com
fingerprint_pin=$(gh variable list --repo "$repo" --json name,value --jq '.[] | select(.name=="UNIREMOTE_DEV_CERT_SHA256") | .value')
existing_secrets=$(gh secret list --repo "$repo" --json name --jq '.[] | select(.name=="UNIREMOTE_DEV_KEYSTORE_BASE64" or .name=="UNIREMOTE_DEV_KEYSTORE_PASSWORD") | .name')
if [[ ! -f "$keyfile" && ( -n "$fingerprint_pin" || -n "$existing_secrets" ) ]]; then
  echo "Signing was already configured or partially configured."
  echo "Restore your original encrypted key to $keyfile, rather than generating a new one."
  exit 1
fi

mkdir -p "$folder"
chmod 700 "$folder"
work=$(mktemp -d)
cleanup() {
  unset UNIREMOTE_LOCAL_KEY_PASSWORD confirmation
  rm -rf -- "$work"
}
trap cleanup EXIT

read -r -s -p 'Preview keystore password (12+ printable ASCII characters, no spaces): ' UNIREMOTE_LOCAL_KEY_PASSWORD
echo
export UNIREMOTE_LOCAL_KEY_PASSWORD
if [[ ! "$UNIREMOTE_LOCAL_KEY_PASSWORD" =~ ^[!-~]{12,}$ ]]; then
  echo "Choose a password with at least 12 printable ASCII characters and no spaces."
  exit 1
fi
if [[ ! -f "$keyfile" ]]; then
  read -r -s -p 'Confirm the new password: ' confirmation
  echo
  [[ "$confirmation" == "$UNIREMOTE_LOCAL_KEY_PASSWORD" ]] || { echo "Passwords do not match."; exit 1; }
  unset confirmation
  echo "Generating your encrypted permanent preview key..."
  openssl req -new -x509 -newkey rsa:3072 -sha256 -days 15000 \
    -subj '/CN=UniRemote Development/O=Geeameal' \
    -addext 'basicConstraints=critical,CA:FALSE' \
    -passout env:UNIREMOTE_LOCAL_KEY_PASSWORD \
    -keyout "$work/key.pem" -out "$work/cert.pem"
  openssl pkcs12 -export -name uniremote-dev \
    -inkey "$work/key.pem" -in "$work/cert.pem" \
    -passin env:UNIREMOTE_LOCAL_KEY_PASSWORD \
    -passout env:UNIREMOTE_LOCAL_KEY_PASSWORD \
    -out "$work/preview.p12"
  # No overwriting an existing key. Use the original key on future runs.
  cp -n "$work/preview.p12" "$keyfile"
  chmod 600 "$keyfile"
fi

fingerprint=$(openssl pkcs12 -in "$keyfile" -clcerts -nokeys \
  -passin env:UNIREMOTE_LOCAL_KEY_PASSWORD | openssl x509 -outform DER |
  sha256sum | cut -d ' ' -f 1)
[[ "$fingerprint" =~ ^[0-9a-f]{64}$ ]] || { echo "Invalid certificate fingerprint."; exit 1; }
if [[ -n "$fingerprint_pin" && "$fingerprint_pin" != "$fingerprint" ]]; then
  echo "Certificate differs from the registered signer. Restore the original key."
  exit 1
fi

echo "Public certificate SHA-256: $fingerprint"
echo "Encrypted private keystore: $keyfile"
echo "Keep a secure backup of this file and its password. Never share them."
read -r -p "Save signing credentials as encrypted Actions secrets in $repo? Type YES: " approval
[[ "$approval" == YES ]] || { echo "Stopped. The local keystore is retained."; exit 0; }

base64 -w0 "$keyfile" | gh secret set UNIREMOTE_DEV_KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$UNIREMOTE_LOCAL_KEY_PASSWORD" | gh secret set UNIREMOTE_DEV_KEYSTORE_PASSWORD --repo "$repo"
if [[ -z "$fingerprint_pin" ]]; then
  gh variable set UNIREMOTE_DEV_CERT_SHA256 --repo "$repo" --body "$fingerprint"
fi
echo "Preview signing configured."
echo "Make a secure backup before uninstalling Termux or resetting your phone."
if gh workflow run android-ci.yml --repo "$repo" --ref main; then
  echo "Build requested: https://github.com/geeameal/UniRemote/actions"
else
  echo "Run Android CI manually at https://github.com/geeameal/UniRemote/actions"
fi
