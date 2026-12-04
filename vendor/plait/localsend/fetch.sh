#!/usr/bin/env bash
# Fetches the pinned LocalSend release APK next to this script (sync-vendor.sh runs it, so every ROM build has it).
# Kept out of git (46 MB a release); the SHA-256 is GitHub's published digest, checked before use.
# To update: change VERSION and SHA256 (GitHub API: releases/latest -> assets[].digest), build, check, commit.
# Same developer key as the F-Droid build, so F-Droid/Obtainium updates install over the ROM copy.
set -euo pipefail
VERSION=1.19.0
SHA256=bdc69f794ef493dbcf437f2ba8d959ece1712eff50f3f6274970f11c5bdb1bce
URL="https://github.com/localsend/localsend/releases/download/v$VERSION/LocalSend-$VERSION-android-arm64v8.apk"
here="$(cd "$(dirname "$0")" && pwd)"
apk="$here/LocalSend.apk"
if [ -f "$apk" ] && echo "$SHA256  $apk" | sha256sum -c --quiet 2>/dev/null; then exit 0; fi
tmp="$(mktemp "$here/.LocalSend.XXXXXX")"
trap 'rm -f "$tmp"' EXIT
curl -fsSL --retry 3 -o "$tmp" "$URL"
echo "$SHA256  $tmp" | sha256sum -c --quiet || { echo "LocalSend $VERSION: checksum mismatch, not used" >&2; exit 1; }
mv "$tmp" "$apk"
trap - EXIT
echo "LocalSend $VERSION fetched"
