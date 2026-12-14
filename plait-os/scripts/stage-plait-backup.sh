#!/usr/bin/env bash
# Builds the Plait Backup release APK for the ROM (-PplaitRom=true: no root fallback, the root code is not in the APK) and stages it into the ROM overlay (Soong signs it). Does NOT touch the ROM
# source tree; run scripts/sync-vendor.sh for that.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
app="${PLAIT_BACKUP_SRC:-$HOME/Projects/plait-backup}"
( cd "$app" && ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}" ./gradlew -q assembleRelease -PplaitRom=true )
app_apk=$(bash "$here/scripts/release-apk.sh" "$app/app/build/outputs/apk/release" app.plait.backup)
cp "$app_apk" "$here/rom-overlay/vendor/plait/backup/PlaitBackup.apk"
echo "staged PlaitBackup.apk"
