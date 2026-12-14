#!/usr/bin/env bash
# Regenerates the Google vendor module (vendor/google_devices/husky) for the current tree (after a GrapheneOS sync).
# Downloads the stock factory image the tree expects if it is missing.
set -euo pipefail
SRC="${SRC:-$HOME/grapheneos-2026100600}"
# adevtool treats any stderr line as an error, and the memory-budget notice of our soong_ui patch goes to stderr
export PLAIT_MEM_BUDGET=off
cd "$SRC"
yarn install --cwd vendor/adevtool --frozen-lockfile
source build/envsetup.sh >/dev/null
vendor/adevtool/bin/run generate-all -d husky
cat vendor/google_devices/husky/adevtool-version-check.mk | head -2
