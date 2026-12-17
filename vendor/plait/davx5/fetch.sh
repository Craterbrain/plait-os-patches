#!/usr/bin/env bash
# Fetches the pinned DAVx⁵ release APK next to this script (sync-vendor.sh runs it, so every ROM build has it).
# Kept out of git (18 MB a release); the SHA-256 is GitHub's published digest, checked before use.
# To update: change VERSION, CODE and SHA256 (gh api repos/bitfireAT/davx5-ose/releases/latest -> assets[].digest).
set -euo pipefail
VERSION=4.5.23
CODE=405230001
SHA256=08cde6422f18396316c6890688f1865c3364d5da92fc7127f1ecd2c84d5f88e0
URL="https://github.com/bitfireAT/davx5-ose/releases/download/v$VERSION-ose/davx5-$CODE-$VERSION-ose-release.apk"
here="$(cd "$(dirname "$0")" && pwd)"
apk="$here/DAVx5.apk"
if [ -f "$apk" ] && echo "$SHA256  $apk" | sha256sum -c --quiet 2>/dev/null; then exit 0; fi
tmp="$(mktemp "$here/.DAVx5.XXXXXX")"
trap 'rm -f "$tmp"' EXIT
curl -fsSL --retry 3 -o "$tmp" "$URL"
echo "$SHA256  $tmp" | sha256sum -c --quiet || { echo "DAVx5 $VERSION: checksum mismatch, not used" >&2; exit 1; }
mv "$tmp" "$apk"
trap - EXIT
echo "DAVx5 $VERSION fetched"
