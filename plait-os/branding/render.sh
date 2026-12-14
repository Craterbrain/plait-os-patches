#!/usr/bin/env bash
# Regenerates the logo: src/*.svg (live text, needs the Sora font) -> *.svg with text as outlines -> png/
set -euo pipefail
cd "$(dirname "$0")"
python3 make_logo.py
mkdir -p png
for src in src/*.svg; do
  name=$(basename "$src" .svg)
  inkscape "$src" --export-text-to-path --export-plain-svg --export-filename="$name.svg" 2>/dev/null
  rsvg-convert -w 1024 "$name.svg" -o "png/$name-1024.png"
done
rsvg-convert -w 512 plaitos-mark.svg -o png/plaitos-mark-512.png
rsvg-convert -w 192 plaitos-mark.svg -o png/plaitos-mark-192.png
rsvg-convert -w 48 plaitos-mark.svg -o png/plaitos-mark-48.png
ls png
