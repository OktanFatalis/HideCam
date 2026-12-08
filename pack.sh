#!/usr/bin/env bash
# Build -> strip -> maximum recompression -> zipalign -> compact v2 signature (EC P-256) -> HideCam.apk
set -euo pipefail
cd "$(dirname "$0")"
BT=~/Android/Sdk/build-tools/35.0.0
./gradlew -q assembleRelease --console=plain
SRC=app/build/outputs/apk/release/app-release-unsigned.apk
W=$(mktemp -d)
unzip -q "$SRC" -d "$W/x"
rm -rf "$W/x/META-INF"
( cd "$W/x"
  7z a -tzip -mx=0 ../a.zip resources.arsc >/dev/null
  7z a -tzip -mx=9 -mfb=258 -mpass=15 ../a.zip . -x!resources.arsc >/dev/null )
"$BT/zipalign" -f 4 "$W/a.zip" "$W/b.apk"
python3 -I v2sign.py sign.key.pem sign.crt.pem "$W/b.apk" HideCam.apk
rm -rf "$W"
"$BT/apksigner" verify -v HideCam.apk | head -4
ls -l HideCam.apk
