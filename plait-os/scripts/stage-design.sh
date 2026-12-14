#!/usr/bin/env bash
# Copies plait-design's Android-views half and its icons into the ROM overlay (vendor/plait/design), where SettingsLib,
# Settings, Phone and the other AOSP forks link them. Run it after changing ~/Projects/plait-design.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
src="${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}/views/src/main"
out="$here/rom-overlay/vendor/plait/design/views"
mkdir -p "$out"
rsync -a --delete "$src/java/" "$out/java/"
rsync -a --delete "$src/res/" "$out/res/"
# The Compose half, with the guide's icons as it ships them, for the AOSP apps built on Compose (Files)
compose="$here/rom-overlay/vendor/plait/design/compose"
mkdir -p "$compose"
rsync -a --delete "${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}/design/src/main/java/" "$compose/java/"
rsync -a --delete "${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}/design/src/main/res/" "$compose/res/"
# The icons, with the theme's icon colour (the guide's are plain black, for apps that tint each one themselves)
icons="$here/rom-overlay/vendor/plait/design/icons/res/drawable"
mkdir -p "$icons"
rm -f "$icons"/ps_*.xml
for f in "${PLAIT_DESIGN_SRC:-$HOME/Projects/plait-design}"/design/src/main/res/drawable/ps_*.xml; do
  sed '0,/android:viewportWidth/s//android:tint="?android:attr\/colorControlNormal"\n    android:viewportWidth/' "$f" > "$icons/${f##*/}"
done
echo "staged plait-design views and $(ls "$icons" | wc -l) icons into ${out%/views}"
