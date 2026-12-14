#!/usr/bin/env bash
# Render the PlaitOS Files (DocumentsUI) screens on this computer, no phone needed:
# copies the Plait views and DocumentsUI's resources from the ROM tree, then Roborazzi draws every
# scene (Files, folder grid/list, selection, paste, each picker mode, sort sheet) dark and light.
#   scripts/render-files.sh            -> PNGs in mocks/mock-files/screenshots/
#   scripts/render-files.sh --verify   -> compare against those PNGs instead (fails on a change)
set -euo pipefail
cd "$(dirname "$0")/../mocks"
python3 sync-files-from-tree.py
task=recordRoborazziDebug
[ "${1:-}" = "--verify" ] && task=verifyRoborazziDebug
./gradlew ":mock-files:$task" --console=plain -q
ls mock-files/screenshots/*.png | wc -l | xargs echo "screens:"
