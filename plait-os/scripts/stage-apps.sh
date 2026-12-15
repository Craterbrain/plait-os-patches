#!/usr/bin/env bash
# Builds every PlaitOS app from its own repo and stages the release APKs into the ROM overlay, so a ROM build always
# carries the apps as they are now (build-rom.sh runs this before syncing the overlay; NO_STAGE=1 skips it there).
#
#   scripts/stage-apps.sh                 Broker + Shield + Scan, Boost & EQ, Messages, Plait Backup, Plait Calendar, Network shares, Connect, the design library, the app icons
#   scripts/stage-apps.sh broker backup   only some of them (broker, loudness, messaging, backup, calendar, shares, connect, design, icons)
#
# Stops at the first app that does not build: a failed build leaves the previous APK in the overlay, and a ROM built
# on that would ship stale code without saying so. Angel Launcher is a presigned prebuilt (vendor/plait/angel) and is
# not rebuilt here. Each Gradle daemon is stopped afterwards so it does not hold memory through the ROM build.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"

declare -A SCRIPT=([broker]=stage-broker.sh [loudness]=stage-loudness.sh [messaging]=stage-messaging.sh [backup]=stage-plait-backup.sh [calendar]=stage-calendar.sh [shares]=stage-shares.sh [connect]=stage-connect.sh [design]=stage-design.sh [icons]=stage-app-icons.sh)
declare -A REPO=([broker]="$HOME/Projects/plait-broker" [loudness]="${LOUDNESS_SRC:-$HOME/Projects/loudness-boost}"
                 [messaging]="${PLAIT_MESSAGING_SRC:-$HOME/Projects/plait-messaging}" [backup]="${PLAIT_BACKUP_SRC:-$HOME/Projects/plait-backup}" [calendar]="$HERE/../apps/calendar" [shares]="${PLAIT_SHARES_SRC:-$HOME/Projects/plait-shares}" [connect]="${PLAIT_CONNECT_SRC:-$HOME/Projects/plait-connect}" [design]="${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}" [icons]="${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}")
ORDER=(broker loudness messaging backup calendar shares connect design icons)
[ "$#" -gt 0 ] && ORDER=("$@")

for app in "${ORDER[@]}"; do
  [ -n "${SCRIPT[$app]:-}" ] || { echo "unknown app '$app' (known: ${!SCRIPT[*]})" >&2; exit 2; }
done

stop_daemons() {
  for app in "${ORDER[@]}"; do
    [ -x "${REPO[$app]}/gradlew" ] && (cd "${REPO[$app]}" && ./gradlew -q --stop >/dev/null 2>&1) || true
  done
}
trap stop_daemons EXIT

for app in "${ORDER[@]}"; do
  echo "== staging $app (${SCRIPT[$app]})"
  if ! "$HERE/${SCRIPT[$app]}"; then
    echo "error: $app did not build; the overlay still has its previous APK. Fix it, or rerun with NO_STAGE=1 to build the ROM with what is staged." >&2
    exit 1
  fi
done
echo "== staged: ${ORDER[*]}"
