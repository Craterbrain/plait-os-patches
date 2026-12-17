#!/usr/bin/env bash
# Proves the public build instructions: builds PlaitOS from a fresh clone of github.com/Craterbrain/plait-os-patches
# exactly as its BUILD.md says, in this source tree, signs it with the personal keys (~/plait-keys/husky), then puts
# the tree back and compares the result with the newest rom-full build.
#
#   scripts/public-build.sh            (watchdog preset: public-full)
#
# Steps (BUILD.md's numbering):
#   prep   every patched project goes to a branch "public-build" at the GrapheneOS tag (the plaitos branches are left
#          as they are; the branch each project was on is saved and restored at the end, even after a failure)
#   3-5    fresh clone (with submodules) -> apply-patches.sh -> build-apps.sh -> copy its vendor/plait into the tree
#   6      adevtool generate-all -d husky (PLAIT_MEM_BUDGET=off)
#   7      lunch plait_husky-cur-user; m target-files-package otatools-package;
#          copy plait_husky-* to releases/<n>/husky-*
#   9      generate-release.sh with the personal keys (TMPDIR on disk)
#   after  the release moves to work/public-build-<n>/ (out of releases/, so make-ota and prune never take it for a
#          personal build); projects back on their branches; vendor/plait re-synced from rom-overlay (sync-vendor.sh);
#          target files compared entry by entry with the newest personal build -> work/public-build-<n>/COMPARE.txt
#
# Nothing is deleted from the tree's git history: the public-build branches stay for inspection (git branch -D them
# when done). out/ is shared, so the next rom-full rebuilds what differs.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
KEYS="${KEYS:-$HOME/plait-keys/husky}"
PUBLIC_URL="${PUBLIC_URL:-https://github.com/Craterbrain/plait-os-patches.git}"
TAG="${TAG:-2026121000}"
DEVICE=husky
STATE="${STATE:-$HOME/.cache/plait-public-build}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

die() { echo "ERROR: $*" >&2; exit 1; }
say() { printf '\n== %s (%s) ==\n' "$1" "$(date +%H:%M:%S)"; }

mkdir -p "$STATE"
ORIG="$STATE/original-branches"   # "<project> <branch>" lines; kept across watchdog restarts until restored

# ---------------------------------------------------------------- preflight
say "Preflight"
[ -d "$SRC/build/soong" ] || die "no source tree at $SRC"
[ -f "$KEYS/releasekey.pk8" ] && [ -f "$KEYS/keys.pass" ] || die "no personal keys at $KEYS"
if pgrep -f 'out/host/linux-x86/bin/(soong_ui|ninja|siso)|out/soong/.*soong_build' >/dev/null 2>&1; then
  die "another Soong/ninja build is running in the tree; wait for it to finish"
fi
command -v repo >/dev/null || die "repo not found"

rm -rf "$STATE/patches"
say "Step 3: fresh clone of $PUBLIC_URL"
git clone -q --recurse-submodules "$PUBLIC_URL" "$STATE/patches"
PATCHES="$STATE/patches"
echo "public repo at $(git -C "$PATCHES" log -1 --format='%h %s')"

# The projects apply-patches.sh touches
mapfile -t PROJECTS < <(sed -n 's/^  \[[A-Za-z0-9_]*\]=\(.*\)$/\1/p' "$PATCHES/apply-patches.sh")
[ "${#PROJECTS[@]}" -gt 10 ] || die "could not read the project list from apply-patches.sh"

restore() {
  [ -f "$ORIG" ] || return 0
  say "Putting the tree back on its own branches"
  local p b fail=0
  while read -r p b; do
    git -C "$SRC/$p" checkout -q "$b" 2>/dev/null || { echo "  could not switch $p back to $b" >&2; fail=1; }
  done < "$ORIG"
  "$HERE/scripts/sync-vendor.sh" >/dev/null && echo "  vendor/plait re-synced from rom-overlay"
  rm -f "$SRC/keys/$DEVICE"
  [ "$fail" = 1 ] || rm -f "$ORIG"
}
trap restore EXIT

if [ ! -f "$ORIG" ]; then
  for p in "${PROJECTS[@]}"; do
    g() { git -C "$SRC/$p" "$@"; }
    [ -z "$(g status --porcelain --untracked-files=no)" ] || die "$p has uncommitted changes; commit or stash them first"
    b="$(g rev-parse --abbrev-ref HEAD)"
    [ "$b" != HEAD ] || die "$p is on a detached HEAD; put it on a branch first"
    [ "$b" != public-build ] || die "$p is already on public-build but $ORIG is missing; switch it back by hand"
    echo "$p $b"
  done > "$ORIG.tmp"
  mv "$ORIG.tmp" "$ORIG"
fi
for p in "${PROJECTS[@]}"; do
  git -C "$SRC/$p" checkout -q -B public-build "refs/remotes/m/refs/tags/$TAG"
done
echo "${#PROJECTS[@]} projects on public-build at $TAG"

# ---------------------------------------------------------------- BUILD.md steps 4-9
say "Step 4: apply-patches.sh"
bash "$PATCHES/apply-patches.sh" "$PATCHES" "$SRC"

say "Step 5: build-apps.sh and vendor/plait"
"$PATCHES/build-apps.sh"
rm -rf "$SRC/vendor/plait" && cp -a "$PATCHES/vendor/plait" "$SRC/vendor/plait"

cd "$SRC"
say "Step 6: adevtool"
yarn --cwd vendor/adevtool/ install --frozen-lockfile >/dev/null
( set +u; source build/envsetup.sh >/dev/null; PLAIT_MEM_BUDGET=off vendor/adevtool/bin/run generate-all -d husky )

say "Step 7: build"
export BUILD_NUMBER="${BUILD_NUMBER:-$(cat "$STATE/build-number" 2>/dev/null || date -u +%Y%m%d%H%M)}"
echo "$BUILD_NUMBER" > "$STATE/build-number"   # a watchdog restart resumes the same build
echo "build number: $BUILD_NUMBER"
set +u
source build/envsetup.sh >/dev/null
lunch plait_husky-cur-user >/dev/null
set -u
m target-files-package otatools-package
mkdir -p "releases/$BUILD_NUMBER"
# Husky is Soong-only from 2026121000. Match GrapheneOS script/finalize.sh.
intermediates=out/soong/.intermediates
targets=("$intermediates/build/soong/fsgen/plait_husky_generated_device"/*/target_files.zip)
[[ ${#targets[@]} -eq 1 && -f ${targets[0]} ]] || { echo "Expected one target_files.zip, got ${targets[*]}" >&2; exit 1; }
TF="${targets[0]}"
OT="$intermediates/build/make/tools/otatools_package/otatools-package/linux_glibc_x86_64/gen/otatools.zip"
cp "$TF" "releases/$BUILD_NUMBER/husky-target_files.zip"
cp "$OT" "releases/$BUILD_NUMBER/husky-otatools.zip"

say "Step 9: sign with the personal keys"
mkdir -p keys
[ ! -e "keys/$DEVICE" ] || [ -L "keys/$DEVICE" ] || die "keys/$DEVICE in the tree is a real directory; not touching it"
ln -sfn "$KEYS" "keys/$DEVICE"
mkdir -p "$HOME/.cache/plait-tmp"
( export TMPDIR="$HOME/.cache/plait-tmp"; password="$(cat "$KEYS/keys.pass")" script/generate-release.sh "$DEVICE" "$BUILD_NUMBER" )
rm -f "keys/$DEVICE"

# ---------------------------------------------------------------- results
DEST="$HERE/work/public-build-$BUILD_NUMBER"
rm -rf "$DEST"
mv "releases/$BUILD_NUMBER" "$DEST"
rm -f "$STATE/build-number"
restore
trap - EXIT

say "Comparing with the newest personal build"
PERSONAL="$(ls -d "$SRC"/releases/*/ | sort | tail -1)"
python3 -I - "$PERSONAL/$DEVICE-target_files.zip" "$DEST/$DEVICE-target_files.zip" <<'PY' | tee "$DEST/COMPARE.txt"
import sys, zipfile, collections
a, b = (zipfile.ZipFile(p) for p in sys.argv[1:3])
ea = {i.filename: i for i in a.infolist() if not i.is_dir()}
eb = {i.filename: i for i in b.infolist() if not i.is_dir()}
same = [n for n in ea if n in eb and ea[n].CRC == eb[n].CRC and ea[n].file_size == eb[n].file_size]
diff = sorted(n for n in ea if n in eb and n not in set(same))
only_a, only_b = sorted(set(ea) - set(eb)), sorted(set(eb) - set(ea))
print(f"personal: {sys.argv[1]}\npublic:   {sys.argv[2]}\n")
print(f"identical files: {len(same)}   different: {len(diff)}   only personal: {len(only_a)}   only public: {len(only_b)}\n")
groups = collections.Counter(n.split('/')[0] + ('/' + n.split('/')[1] if n.count('/') > 1 else '') for n in diff)
print("different, by folder:")
for g, c in groups.most_common():
    print(f"  {c:6d}  {g}")
print("\ndifferent files (first 200):")
for n in diff[:200]:
    print("  " + n)
for title, names in (("only in personal", only_a), ("only in public", only_b)):
    if names:
        print(f"\n{title}:")
        for n in names[:100]:
            print("  " + n)
PY
echo
echo "Public-route build (signed with the personal keys): $DEST"
