#!/usr/bin/env bash
# Build Connect (the KDE Connect UI fork) for import and signing by the ROM build (vendor/plait/connect).
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="${PLAIT_CONNECT_SRC:-$HOME/Projects/plait-connect}"
(cd "$source_dir" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew assembleRelease && ./gradlew -q --stop)
app_apk=$(bash "$here/scripts/release-apk.sh" "$source_dir/build/outputs/apk/release" app.plait.connect)
install -m 644 "$app_apk" "$here/rom-overlay/vendor/plait/connect/PlaitConnect.apk"
echo "staged PlaitConnect.apk"
