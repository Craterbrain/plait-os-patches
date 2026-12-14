#!/usr/bin/env bash
# Adds a disk-backed swap file BEHIND zram, so the ROM build has room to spill instead of being killed.
#
# Why: this machine has 30 GB RAM and a 30.5 GB zram swap (zstd, ~4.4:1, already tuned). systemd-oomd kills a cgroup
# when swap use passes 90% (and under sustained memory pressure). On 2026-11-15 a full ROM build plus the idle desktop
# filled the zram device within two minutes and oomd killed the build four times. zram and zswap both live in RAM and
# add no capacity; a swap file on the NVMe does. zram keeps its priority (100), so it is still used first and the file
# (priority 10) only takes the overflow: day to day nothing changes, the total just goes from 30 GB to ~94 GB, so the
# 90% line is far away. (zswap on top of zram would compress every page twice, so it is not used.)
#
#   sudo scripts/setup-swap.sh                 add a 64 GB swap file (/swap/swapfile), now and at every boot
#   sudo scripts/setup-swap.sh --size 96       another size in GB
#        scripts/setup-swap.sh --dry-run       show what would be done (no root needed, nothing changed)
#   sudo scripts/setup-swap.sh --remove        take it out again
set -euo pipefail

SIZE=64 MODE=add DRY=0
DIR=/swap
FILE=/swap/swapfile
while [ $# -gt 0 ]; do
  case "$1" in
    --size) SIZE="${2:?--size needs a number of GB}"; shift 2 ;;
    --remove) MODE=remove; shift ;;
    --dry-run) DRY=1; shift ;;
    -h|--help) sed -n '2,15p' "$0"; exit 0 ;;
    *) echo "unknown option $1 (see --help)"; exit 2 ;;
  esac
done
[[ "$SIZE" =~ ^[0-9]+$ ]] && [ "$SIZE" -ge 8 ] && [ "$SIZE" -le 512 ] || { echo "--size must be 8 to 512 (GB)"; exit 2; }

run() { echo "+ $*"; [ "$DRY" = 1 ] || "$@"; }
[ "$DRY" = 1 ] || [ "$(id -u)" = 0 ] || { echo "needs root: sudo $0 $*"; exit 1; }

FSTYPE="$(findmnt -no FSTYPE /)"

if [ "$MODE" = remove ]; then
  if swapon --show=NAME --noheadings | grep -qx "$FILE"; then run swapoff "$FILE"; fi
  if [ "$DRY" = 1 ]; then echo "+ remove the $FILE line from /etc/fstab"
  else sed -i '\|^/swap/swapfile[[:space:]]|d' /etc/fstab; fi
  if [ -e /swap/swapfile ]; then run rm -f /swap/swapfile; fi
  if [ "$FSTYPE" = btrfs ] && btrfs subvolume show "$DIR" >/dev/null 2>&1; then run btrfs subvolume delete "$DIR"; fi
  echo "removed"
  exit 0
fi

if swapon --show=NAME --noheadings | grep -qx "$FILE"; then
  echo "$FILE is already active:"; swapon --show; exit 0
fi

AVAIL_GB=$(df -BG --output=avail / | tail -1 | tr -dc 0-9)
[ "$AVAIL_GB" -ge $((SIZE + 25)) ] || { echo "only ${AVAIL_GB} GB free on /; need ${SIZE} GB plus room to work"; exit 1; }
echo "filesystem: $FSTYPE, free: ${AVAIL_GB} GB, creating ${SIZE} GB at $FILE (priority 10, below zram's 100)"

case "$FSTYPE" in
  btrfs)
    # A swap file must not be compressed or copy-on-write, and must not sit in a snapshotted subvolume:
    # its own subvolume, and btrfs's own helper (btrfs-progs >= 6.1) that sets that up
    btrfs filesystem mkswapfile --help >/dev/null 2>&1 || { echo "btrfs-progs too old for 'btrfs filesystem mkswapfile'"; exit 1; }
    [ -d "$DIR" ] || run btrfs subvolume create "$DIR"
    run btrfs filesystem mkswapfile --size "${SIZE}g" "$FILE" ;;
  ext4|xfs)
    [ -d "$DIR" ] || run mkdir -p "$DIR"
    run fallocate -l "${SIZE}G" "$FILE"
    run chmod 600 "$FILE"
    run mkswap "$FILE" ;;
  *) echo "unsupported filesystem $FSTYPE for a swap file"; exit 1 ;;
esac

run swapon --priority 10 "$FILE"
if grep -qs '^/swap/swapfile[[:space:]]' /etc/fstab; then
  echo "(fstab already has it)"
elif [ "$DRY" = 1 ]; then
  echo "+ append to /etc/fstab: /swap/swapfile none swap defaults,pri=10 0 0"
else
  echo "/swap/swapfile none swap defaults,pri=10 0 0" >> /etc/fstab
fi
echo; swapon --show
echo "done. To undo: sudo $0 --remove"
