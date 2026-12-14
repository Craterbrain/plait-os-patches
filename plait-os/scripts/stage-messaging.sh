#!/usr/bin/env bash
# Build Plait Messages for import and signing by the ROM build.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="${PLAIT_MESSAGING_SRC:-$HOME/Projects/plait-messaging}"
(cd "$source_dir" && ./gradlew :app:assembleRelease)
apk=$(bash "$here/scripts/release-apk.sh" "$source_dir/app/build/outputs/apk/release" com.android.messaging)
install -m 644 "$apk" "$here/rom-overlay/vendor/plait/messaging/PlaitMessaging.apk"
