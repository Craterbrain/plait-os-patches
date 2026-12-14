#!/usr/bin/env bash
# Build Plait Calendar for import and signing by the ROM build.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="$here/apps/calendar"
(cd "$source_dir" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew :app:assembleRelease)
app_apk=$(bash "$here/scripts/release-apk.sh" "$source_dir/app/build/outputs/apk/release" app.plait.calendar)
install -m 644 "$app_apk" \
    "$here/rom-overlay/vendor/plait/calendar/PlaitCalendar.apk"
