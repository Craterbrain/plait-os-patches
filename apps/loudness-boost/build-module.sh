#!/usr/bin/env bash
# Builds the APK and packs it into a Magisk module zip that installs it as a persistent system app.
set -euo pipefail
cd "$(dirname "$0")"
ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew -q assembleRelease
stage=$(mktemp -d)
trap 'rm -rf -- "$stage"' EXIT
module="$stage/module"
mkdir -p "$module/system/priv-app/LoudnessBoost"
cp -r magisk/. "$module/"
cp app/build/outputs/apk/release/app-release.apk "$module/system/priv-app/LoudnessBoost/LoudnessBoost.apk"
(cd "$module" && zip -qr9 "$stage/loudness-boost-magisk.zip" .)
mv -f -- "$stage/loudness-boost-magisk.zip" loudness-boost-magisk.zip
echo "built $(pwd)/loudness-boost-magisk.zip"
