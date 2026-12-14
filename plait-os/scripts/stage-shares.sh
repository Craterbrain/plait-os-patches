#!/usr/bin/env bash
# Build Network shares for import and signing by the ROM build (vendor/plait/shares).
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="${PLAIT_SHARES_SRC:-$HOME/Projects/plait-shares}"
(cd "$source_dir" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew :app:assembleRelease)
app_apk=$(bash "$here/scripts/release-apk.sh" "$source_dir/app/build/outputs/apk/release" app.plait.shares)
install -m 644 "$app_apk" \
    "$here/rom-overlay/vendor/plait/shares/PlaitShares.apk"
