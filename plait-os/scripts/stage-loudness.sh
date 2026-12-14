#!/usr/bin/env bash
# Builds the Loudness Boost release APK and stages it into the ROM overlay (Soong signs it). Does NOT touch the ROM
# source tree; run scripts/sync-vendor.sh for that.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
app="${LOUDNESS_SRC:-$HOME/Projects/loudness-boost}"
( cd "$app" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew -q assembleRelease )
app_apk=$(bash "$here/scripts/release-apk.sh" "$app/app/build/outputs/apk/release" app.loudness)
cp "$app_apk" "$here/rom-overlay/vendor/plait/loudness/LoudnessBoost.apk"
cp "$app/magisk/system/etc/permissions/privapp-permissions-app.loudness.xml" "$here/rom-overlay/vendor/plait/loudness/"
echo "staged LoudnessBoost.apk"
