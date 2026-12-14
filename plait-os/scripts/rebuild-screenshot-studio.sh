#!/usr/bin/env bash
# Refresh the Studio bundle from the current app and ROM source checkouts.
set -euo pipefail

usage() {
  printf '%s\n' "Usage: $0 [--pull] [--offline] [--no-rom-sync] [--install ADB_SERIAL]"
}

pull=false
rom_sync=true
device=
gradle_args=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --pull) pull=true ;;
    --offline) gradle_args+=(--offline) ;;
    --no-rom-sync) rom_sync=false ;;
    --install)
      if [ "$#" -lt 2 ] || [[ "$2" == -* ]] || [ -z "$2" ]; then usage >&2; exit 2; fi
      device=$2
      shift ;;
    -h|--help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
  esac
  shift
done

repo="$(cd "$(dirname "$0")/.." && pwd)"
projects="$(dirname "$repo")"
avs_checkout="${PLAIT_AVS_CHECKOUT:-$HOME/Documents/avs-public}"
export PLAIT_AVS_CHECKOUT="$avs_checkout"
broker="$projects/plait-broker"
backup="$projects/plait-backup"
messaging="$projects/plait-messaging"
loudness="$projects/loudness-boost"
design="$projects/plait-design"

for checkout in "$broker" "$backup" "$messaging" "$loudness" "$repo/mocks"; do
  if [ ! -x "$checkout/gradlew" ]; then
    printf 'Missing Gradle wrapper in %s\n' "$checkout" >&2
    exit 1
  fi
done
if [ ! -d "$design/design" ] || [ ! -x "$avs_checkout/android/build-screenshot.sh" ]; then
  printf 'Missing Plait Design or the AVS screenshot builder (%s, %s)\n' "$design" "$avs_checkout" >&2
  exit 1
fi

if "$pull"; then
  checkouts=("$repo" "$design" "$broker" "$backup" "$messaging" "$loudness" "$avs_checkout")
  # Check every checkout before pulling any of them. The ROM tree is read locally.
  for checkout in "${checkouts[@]}"; do
    if [ -n "$(git -C "$checkout" status --porcelain)" ]; then
      printf 'Cannot pull a checkout with local changes: %s\n' "$checkout" >&2
      exit 1
    fi
    git -C "$checkout" rev-parse --verify --quiet '@{upstream}' >/dev/null || {
      printf 'No configured Git upstream: %s\n' "$checkout" >&2
      exit 1
    }
  done
  for checkout in "${checkouts[@]}"; do
    git -C "$checkout" pull --ff-only
  done
fi

if "$rom_sync"; then
  python3 "$repo/mocks/sync-from-tree.py"
fi

build_gradle() {
  local checkout=$1
  shift
  printf '\nBuilding %s\n' "$(basename "$checkout")"
  (cd "$checkout" && ./gradlew "${gradle_args[@]}" "$@")
}

build_gradle "$broker" :scanner:assembleScreenshot :broker:assembleScreenshot :shield:assembleScreenshot
build_gradle "$backup" :app:assembleScreenshot
build_gradle "$messaging" :app:assembleScreenshot
build_gradle "$loudness" :app:assembleScreenshot
"$avs_checkout/android/build-screenshot.sh"
build_gradle "$repo/mocks" :screenshot-studio:assembleDebug :mock-settings:assembleDebug :mock-peek:assembleDebug :mock-slimrecents:assembleDebug

if [ -n "$device" ]; then
  "$repo/scripts/install-screenshot-studio.sh" "$device"
fi
printf '\nScreenshot Studio and all fixture APKs rebuilt.\n'
