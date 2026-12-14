#!/usr/bin/env bash
# Install the separately packaged screenshot apps in one ADB transaction.
set -euo pipefail
if [ "$#" -ne 1 ]; then
  echo "Usage: $0 ADB_SERIAL" >&2
  exit 2
fi
repo="$(cd "$(dirname "$0")/.." && pwd)"
projects="$(dirname "$repo")"
avs_checkout="${PLAIT_AVS_CHECKOUT:-$HOME/Documents/avs-public}"
apks=(
  "$repo/mocks/screenshot-studio/build/outputs/apk/debug/screenshot-studio-debug.apk"
  "$repo/mocks/mock-settings/build/outputs/apk/debug/mock-settings-debug.apk"
  "$repo/mocks/mock-peek/build/outputs/apk/debug/mock-peek-debug.apk"
  "$repo/mocks/mock-slimrecents/build/outputs/apk/debug/mock-slimrecents-debug.apk"
  "$projects/plait-broker/broker/build/outputs/apk/screenshot/broker-screenshot.apk"
  "$projects/plait-broker/shield/build/outputs/apk/screenshot/shield-screenshot.apk"
  "$projects/plait-broker/scanner/build/outputs/apk/screenshot/scanner-screenshot.apk"
  "$projects/plait-backup/app/build/outputs/apk/screenshot/app-screenshot.apk"
  "$projects/plait-messaging/app/build/outputs/apk/screenshot/app-screenshot.apk"
  "$projects/loudness-boost/app/build/outputs/apk/screenshot/app-screenshot.apk"
  "$avs_checkout/android/build/screenshot/avs-screenshot.apk"
)
for apk in "${apks[@]}"; do
  if [ ! -s "$apk" ]; then
    echo "Missing screenshot APK: $apk" >&2
    exit 1
  fi
done
adb -s "$1" install-multi-package -r "${apks[@]}"
