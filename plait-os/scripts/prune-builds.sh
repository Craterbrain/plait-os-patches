#!/usr/bin/env bash
# Keep only the N newest PlaitOS builds (default 2) and delete the rest, to cap disk use -- each husky
# build is ~17 GB in the source tree's releases/ plus ~5 GB in work/. Two is the minimum that still allows
# an incremental OTA: the current build and the one before it (its diff base, see scripts/make-ota.sh inc).
# For each pruned build <b> it removes:  $SRC/releases/<b>/  and  work/rom-<b>/ (and work/rom-<b>-*/).
#
#   scripts/prune-builds.sh                keep the 2 newest, delete older
#   scripts/prune-builds.sh --keep N       keep the N newest instead
#   scripts/prune-builds.sh --dry-run      show what would be removed, delete nothing
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
KEEP="${KEEP:-2}" DRY=0
# Output folders <WORK_DIR>/<prefix>-<build>/: work/rom-<build>/ for your builds; scripts/sign-public.sh passes
# SRC=~/plaitos-public WORK_DIR=~/plaitos-public/dist and an empty prefix (<build>/)
WP="${WORK_PREFIX-rom}"
WD="${WORK_DIR:-$HERE/work}"
while [ $# -gt 0 ]; do
  case "$1" in
    --keep) KEEP="${2:?--keep needs a number}"; shift 2 ;;
    --dry-run|-n) DRY=1; shift ;;
    -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
    *) echo "unknown option $1 (see --help)" >&2; exit 2 ;;
  esac
done
[[ "$KEEP" =~ ^[0-9]+$ ]] && [ "$KEEP" -ge 1 ] || { echo "ERROR: --keep needs a whole number >= 1" >&2; exit 2; }
[ -d "$SRC/releases" ] || { echo "no releases/ at $SRC -- nothing to prune"; exit 0; }

# Every build in releases/, newest first. Build numbers lead with a fixed-width yyyymmddHHMM digit prefix
# (then an optional .<securitypatch>), so a lexical sort orders them by build time.
mapfile -t builds < <(for d in "$SRC"/releases/*/; do [ -d "$d" ] && basename "$d"; done | sort -r)
if [ "${#builds[@]}" -le "$KEEP" ]; then
  echo "nothing to prune: ${#builds[@]} build(s) present, keeping $KEEP"
  exit 0
fi

keep=("${builds[@]:0:$KEEP}")
drop=("${builds[@]:$KEEP}")
echo "keeping ${#keep[@]}: ${keep[*]}"
echo "pruning ${#drop[@]}: ${drop[*]}"
freed=0
for b in "${drop[@]}"; do
  for p in "$SRC/releases/$b" "$WD/${WP:+$WP-}$b" "$WD/${WP:+$WP-}$b"-*; do
    [ -e "$p" ] || continue
    sz="$(du -sh "$p" 2>/dev/null | cut -f1)"
    if [ "$DRY" = 1 ]; then
      echo "  would remove $p ($sz)"
    else
      echo "  removing $p ($sz)"
      rm -rf -- "$p"
    fi
  done
done
[ "$DRY" = 1 ] && echo "(dry run: nothing deleted)" || echo "done."
