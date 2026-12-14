#!/usr/bin/env bash
# Moves the GrapheneOS tree to a release tag: verifies the signed tag, repo init + repo sync. Our commits stay on the
# `plaitos` branches (repo sync leaves branches alone and detaches the project at the new revision); rebase them
# afterwards with scripts/rebase-plaitos.sh OLD_TAG NEW_TAG.
#   scripts/sync-grapheneos.sh 2026111300
set -euo pipefail
TAG="${1:?usage: sync-grapheneos.sh TAG}"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
cd "$SRC"
repo init -q -u https://github.com/GrapheneOS/platform_manifest.git -b "refs/tags/$TAG"
( cd .repo/manifests && git verify-tag "$(git describe)" ) || { echo "tag signature NOT valid"; exit 1; }
echo "tag $TAG: signature ok"
repo sync -c -j"${JOBS:-6}" --no-tags --optimized-fetch --retry-fetches=3 --fail-fast --force-sync
echo "synced to $TAG"
