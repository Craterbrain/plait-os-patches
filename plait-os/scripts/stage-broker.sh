#!/usr/bin/env bash
# Builds the Plait Broker, Plait Shield and Plait Scan release APKs and stages them, with the daemon's launcher and init service, into the ROM
# overlay (Soong re-signs the APK). Does NOT touch the ROM source tree; run scripts/sync-vendor.sh for that.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
src="$here/links/plait-broker"
out="$here/rom-overlay/vendor/plait/broker"

(cd "$src" && ./gradlew -q :broker:assembleRelease :shield:assembleRelease :scanner:assembleRelease && ./gradlew -q --stop)
broker_apk=$(bash "$here/scripts/release-apk.sh" "$src/broker/build/outputs/apk/release" app.plait.broker)
cp -v "$broker_apk" "$out/PlaitBroker.apk"
cp -v "$src/system/bin/plait-broker" "$out/plait-broker"
cp -v "$src/system/etc/init/plait_broker.rc" "$out/plait_broker.rc"
shield_apk=$(bash "$here/scripts/release-apk.sh" "$src/shield/build/outputs/apk/release" app.plait.shield)
cp -v "$shield_apk" "$here/rom-overlay/vendor/plait/shield/PlaitShield.apk"
mkdir -p "$here/rom-overlay/vendor/plait/scan"
scanner_apk=$(bash "$here/scripts/release-apk.sh" "$src/scanner/build/outputs/apk/release" app.plait.scan)
cp -v "$scanner_apk" "$here/rom-overlay/vendor/plait/scan/PlaitScan.apk"
