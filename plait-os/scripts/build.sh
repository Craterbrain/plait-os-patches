#!/usr/bin/env bash
# Run a GrapheneOS build command for the Pixel 8 Pro with speed settings.
#   scripts/build.sh fast    m services                      # quick dev build of one module (no LTO, no CFI)
#   scripts/build.sh fast    m vendorbootimage vendorkernelbootimage target-files-package
#   scripts/build.sh release m vendorbootimage vendorkernelbootimage target-files-package
# Syncs the overlay into the tree first (scripts/sync-vendor.sh; NO_SYNC=1 to skip).
#
# Why two profiles: native linking with LTO + CFI is the slowest and most memory-hungry step. Soong also limits itself to 2
# "highmem" jobs on a machine with 32 GB of RAM or less. The release profile keeps LTO and CFI (what a daily-driver image should
# have) but lets a few more links run at once and reuses ThinLTO work between builds. The fast profile turns LTO and CFI off:
# much quicker links and less memory, but the result is NOT hardened; use it only for testing.
set -euo pipefail
SRC="${SRC:-$HOME/grapheneos-2026100600}"
PROFILE="${1:?profile: fast | release}"; shift
[ $# -gt 0 ] || { echo "give the build command, e.g.  m services"; exit 2; }

case "$PROFILE" in
  fast)
    export DISABLE_LTO=true ENABLE_CFI=false ;;
  release)
    export USE_THINLTO_CACHE=true ;;
  *) echo "unknown profile $PROFILE"; exit 2 ;;
esac

# Parallelism and soong_build's Go heap limit: NOT set here. PlaitOS's soong_ui patch (rom-overlay/patches/build_soong)
# plans -j, the number of memory-heavy jobs and soong_build's GOMEMLIMIT (whole GiB) from the memory and swap that are
# free when the build starts, keeping the machine under a ceiling (2 points under systemd-oomd's SwapUsedLimit when
# oomd runs, else 88%). soong_build applies GOGC/GOMEMLIMIT itself, outside its ninja command, so a new value never
# re-runs the analysis. Setting NINJA_HIGHMEM_NUM_JOBS, passing -jN, or a smaller GOMEMLIMIT (or GOMEMLIMIT=off) still
# overrides it; PLAIT_MEM_CEILING_PCT / PLAIT_MEM_RESERVE_GB / PLAIT_MEM_BUDGET=off tune it. A fixed GOMEMLIMIT here
# used to hide the budget (the smaller value wins).
#
# Soong's analysis (soong_build, Go) peaked at 21 GB RAM + 16 GB swap on a full re-analysis and was killed by
# systemd-oomd (2026-11-05). A tighter GC keeps its heap closer to the live set, at the cost of some speed.
export GOGC="${GOGC:-50}"

# PlaitOS never ships GrapheneOS's Updater (it checks releases.grapheneos.org for OS updates, which can't install
# over our signing keys anyway). It is only built with OFFICIAL_BUILD=true, so make sure that is never set.
unset OFFICIAL_BUILD

# Every build uses the overlay as it is now (rom-overlay/vendor/plait -> vendor/plait), so a module built on its own
# never picks up a stale copy. NO_SYNC=1 skips it (build-rom.sh syncs once, before lunch).
if [ "${NO_SYNC:-0}" != 1 ]; then
  "$(cd "$(dirname "$0")" && pwd)/sync-vendor.sh"
fi

cd "$SRC"
# shellcheck disable=SC1091
source build/envsetup.sh >/dev/null
lunch "${LUNCH:-plait_husky-cur-user}" || exit 1   # LUNCH=husky-cur-user for stock GrapheneOS
echo "== profile=$PROFILE highmem_jobs=${NINJA_HIGHMEM_NUM_JOBS:-auto (memory budget)} DISABLE_LTO=${DISABLE_LTO:-} ENABLE_CFI=${ENABLE_CFI:-} =="
exec nice -n 10 ionice -c2 -n7 "$@"
