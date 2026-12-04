#!/usr/bin/env bash
# Fetches the pinned DAVx⁵ release APK next to this script (sync-vendor.sh runs it, so every ROM build has it).
# Kept out of git (18 MB a release); the SHA-256 is GitHub's published digest, checked before use.
# To update: change VERSION, CODE and SHA256 (gh api repos/bitfireAT/davx5-ose/releases/latest -> assets[].digest).
set -euo pipefail
VERSION=4.5.22
CODE=405220004
SHA256=2537706a794da52932e5a75a3911fa870b8764e19f7fff3a45fb6062cc38f0ae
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
