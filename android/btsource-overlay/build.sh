#!/usr/bin/env bash
# Builds BtSourceOverlay.apk: a static resource overlay that turns on Bimbi's A2DP source role
# (Bluetooth output to a speaker). Install steps and undo: docs/bimbi-bluetooth.md.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-/root/android-sdk}
BT="$SDK/build-tools/34.0.0"
OUT=build
mkdir -p "$OUT"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$SDK/platforms/android-34/android.jar" \
  --manifest AndroidManifest.xml --min-sdk-version 29 --target-sdk-version 29 "$OUT/res.zip"
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android \
  --out "$OUT/BtSourceOverlay.apk" "$OUT/aligned.apk"
echo "$OUT/BtSourceOverlay.apk"
