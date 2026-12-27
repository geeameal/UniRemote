#!/usr/bin/env python3
"""Generate a signed release policy using the publisher's private RSA PEM key."""
import argparse
import base64
import hashlib
import json
import pathlib
import re
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[1]

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--apk", type=pathlib.Path, required=True)
    p.add_argument("--key", type=pathlib.Path, required=True)
    p.add_argument("--output", type=pathlib.Path, required=True)
    p.add_argument("--previous", type=pathlib.Path)
    args = p.parse_args()
    v = dict(line.split("=", 1) for line in (ROOT / "version.properties").read_text().splitlines() if line)
    code = int(v["versionCode"])
    name = v["versionName"]
    assert code > 0 and re.fullmatch(r"\d+\.\d+\.\d+", name)
    public = base64.b64decode((ROOT / "signing/update-public-key.txt").read_text().strip(), validate=True)
    derived = subprocess.check_output(["openssl", "pkey", "-in", str(args.key), "-pubout", "-outform", "DER"])
    if public != derived:
        raise SystemExit("Signing private key does not match pinned update public key")
    if args.previous:
        envelope = json.loads(args.previous.read_text())
        old = base64.b64decode(envelope["payload"], validate=True)
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            tmp = pathlib.Path(tmp)
            (tmp / "signature.bin").write_bytes(base64.b64decode(envelope["signature"], validate=True))
            (tmp / "public.der").write_bytes(public)
            subprocess.run(["openssl", "dgst", "-sha256", "-keyform", "DER", "-verify", str(tmp / "public.der"), "-signature", str(tmp / "signature.bin")], input=old, check=True)
        previous = json.loads(old)
        if previous["channel"] != "github" or previous["applicationId"] != "com.geeameal.uniremote" or code <= previous["versionCode"]:
            raise SystemExit("Version code must increase from the prior verified release")
    payload = json.dumps({
        "schema": 1, "applicationId": "com.geeameal.uniremote", "channel": "github",
        "versionCode": code, "versionName": name, "sha256": hashlib.sha256(args.apk.read_bytes()).hexdigest()
    }, separators=(",", ":")).encode()
    sig = subprocess.check_output(["openssl", "dgst", "-sha256", "-sign", str(args.key)], input=payload)
    args.output.write_text(json.dumps({
        "payload": base64.b64encode(payload).decode(),
        "signature": base64.b64encode(sig).decode(),
    }, indent=2) + "\n")
if __name__ == "__main__":
    main()
