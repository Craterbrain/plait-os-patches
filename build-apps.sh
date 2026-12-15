#!/usr/bin/env bash
# Builds every app PlaitOS ships from the sources in apps/ and puts the APKs into vendor/plait, next to the modules
# that import them; DAVx5 and LocalSend are fetched from their developers' releases (pinned version and SHA-256).
#
#   ./build-apps.sh [VENDOR_DIR]      VENDOR_DIR defaults to this repo's vendor/plait
#
# Then copy vendor/plait into the tree (see BUILD.md). Needs a JDK 21, the Android SDK (ANDROID_HOME, with
# build-tools 36.0.0, an android-35 or newer platform, and the NDK and CMake that Plait Messages' native GIF code
# uses; Gradle names the versions it wants if they are missing), git, curl and python3.
#
# The APKs are built unsigned or debug-signed: the ROM build signs every one of them with your release key (the
# modules use default_dev_cert), except DAVx5 and LocalSend, which keep their developers' signatures so their own
# updates install over them.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
APPS="$HERE/apps"
VENDOR="$(realpath "${1:-$HERE/vendor/plait}")"
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
# GrapheneOS Messaging, the base of Plait Messages (apps/plait-messaging is a patch series on this tag)
MESSAGING_URL="${MESSAGING_URL:-https://github.com/GrapheneOS/Messaging.git}"
MESSAGING_TAG="${MESSAGING_TAG:-18}"
# Tailscale, the base of the system tunnels (apps/plait-tailscale is a patch series on this commit)
TAILSCALE_URL="${TAILSCALE_URL:-https://github.com/tailscale/tailscale.git}"
TAILSCALE_COMMIT="${TAILSCALE_COMMIT:-6dce0b211825c52461325f914f842e9521e41e48}"

die() { echo "error: $*" >&2; exit 1; }
say() { echo; echo "== $*"; }

[ -d "$VENDOR/broker" ] || die "$VENDOR is not vendor/plait"
[ -d "$ANDROID_HOME/build-tools" ] || die "no Android SDK at $ANDROID_HOME (set ANDROID_HOME)"
command -v java >/dev/null || die "no JDK (java) on PATH"
[ -f "$APPS/angel-launcher/angel-launcher/settings.gradle.kts" ] ||
  die "apps/angel-launcher is empty: git submodule update --init"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# The release APK a Gradle module produced (output-metadata.json names it, signed or unsigned)
release_apk() {
  python3 - "$1/build/outputs/apk/release" <<'PY'
import json, sys
from pathlib import Path
d = Path(sys.argv[1])
m = json.loads((d / "output-metadata.json").read_text())
if len(m["elements"]) != 1:
    sys.exit(f"expected one release APK in {d}")
print(d / m["elements"][0]["outputFile"])
PY
}
gradle() { (cd "$1" && shift && ./gradlew -q --no-daemon "$@"); }
put() { install -D -m 644 "$1" "$VENDOR/$2"; echo "  $2"; }

say "Plait Broker, Plait Shield, Plait Scan"
gradle "$APPS/plait-broker" :broker:assembleRelease :shield:assembleRelease :scanner:assembleRelease
put "$(release_apk "$APPS/plait-broker/broker")" broker/PlaitBroker.apk
put "$(release_apk "$APPS/plait-broker/shield")" shield/PlaitShield.apk
put "$(release_apk "$APPS/plait-broker/scanner")" scan/PlaitScan.apk
put "$APPS/plait-broker/system/bin/plait-broker" broker/plait-broker
put "$APPS/plait-broker/system/etc/init/plait_broker.rc" broker/plait_broker.rc

say "Shizuku placeholder"
OVERLAY="$VENDOR/shizukuplaceholder" sh "$APPS/plait-broker/shizuku-placeholder/build.sh"

say "Boost & EQ"
gradle "$APPS/loudness-boost" assembleRelease
put "$(release_apk "$APPS/loudness-boost/app")" loudness/LoudnessBoost.apk
put "$APPS/loudness-boost/magisk/system/etc/permissions/privapp-permissions-app.loudness.xml" \
    loudness/privapp-permissions-app.loudness.xml

say "Plait Messages (GrapheneOS Messaging $MESSAGING_TAG + apps/plait-messaging)"
git clone -q --depth 1 --branch "$MESSAGING_TAG" --recurse-submodules --shallow-submodules "$MESSAGING_URL" "$WORK/messaging"
git -C "$WORK/messaging" -c user.name=build -c user.email=build@localhost am -q "$APPS"/plait-messaging/*.patch
gradle "$WORK/messaging" :app:assembleRelease
put "$(release_apk "$WORK/messaging/app")" messaging/PlaitMessaging.apk

say "Plait Backup"
gradle "$APPS/plait-backup" assembleRelease -PplaitRom=true
put "$(release_apk "$APPS/plait-backup/app")" backup/PlaitBackup.apk

say "Plait Calendar"
gradle "$APPS/plait-calendar" :app:assembleRelease
put "$(release_apk "$APPS/plait-calendar/app")" calendar/PlaitCalendar.apk

say "Network shares"
gradle "$APPS/plait-shares" :app:assembleRelease
put "$(release_apk "$APPS/plait-shares/app")" shares/PlaitShares.apk

say "Connect (KDE Connect for Android with the PlaitOS front end)"
gradle "$APPS/plait-connect" assembleRelease
put "$(release_apk "$APPS/plait-connect")" connect/PlaitConnect.apk

say "Angel Launcher"
gradle "$APPS/angel-launcher/angel-launcher" :app:assembleRelease
put "$(release_apk "$APPS/angel-launcher/angel-launcher/app")" angel/AngelLauncher.apk

say "System tunnels (Tailscale ${TAILSCALE_COMMIT:0:9} + apps/plait-tailscale)"
# Tailscale's own Go toolchain is fetched by its ./tool/go (into ~/.cache/tailscale-go)
git init -q "$WORK/tailscale"
git -C "$WORK/tailscale" fetch -q --depth 1 "$TAILSCALE_URL" "$TAILSCALE_COMMIT"
git -C "$WORK/tailscale" checkout -q FETCH_HEAD
git -C "$WORK/tailscale" -c user.name=build -c user.email=build@localhost am -q "$APPS"/plait-tailscale/*.patch
"$WORK/tailscale/cmd/plait-tunnels/build.sh" arm64 "$VENDOR/tunnels"

say "DAVx5 and LocalSend (developers' releases, checksums pinned in fetch.sh)"
bash "$VENDOR/davx5/fetch.sh"
bash "$VENDOR/localsend/fetch.sh"

say "Done: every APK is in $VENDOR"
