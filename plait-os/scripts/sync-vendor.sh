#!/usr/bin/env bash
# Copies rom-overlay/vendor/plait into the GrapheneOS tree as vendor/plait. A copy, not a symlink: Soong does
# not reliably follow symlinked directories when it looks for Android.bp files.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
# Prebuilts kept out of git (pinned by version and SHA-256) are fetched first
"$here/rom-overlay/vendor/plait/localsend/fetch.sh"
"$here/rom-overlay/vendor/plait/davx5/fetch.sh"
rsync -a --delete "$here/rom-overlay/vendor/plait/" "$SRC/vendor/plait/"
echo "synced to $SRC/vendor/plait"
