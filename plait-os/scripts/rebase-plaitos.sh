#!/usr/bin/env bash
# Moves PlaitOS's own commits onto a new GrapheneOS release, after scripts/sync-grapheneos.sh NEW has synced the tree.
#
#   scripts/rebase-plaitos.sh --check OLD NEW   what would be rebased (nothing is changed)
#   scripts/rebase-plaitos.sh OLD NEW           rebase, then re-export rom-overlay/patches
#   e.g. scripts/sync-grapheneos.sh 2026111800 && scripts/rebase-plaitos.sh 2026111300 2026111800
#
# Our commits live on a `plaitos` branch in each project that has any (repo sync leaves branches alone and only moves
# the checkout). repo also keeps, in every project, refs/remotes/m/refs/tags/<tag>: that project's revision in the
# manifest of <tag>. Those are the old and new bases, so each project is rebased with
#   git rebase --onto m/refs/tags/NEW m/refs/tags/OLD plaitos
# which carries exactly our commits, also where GrapheneOS rewrote its own history between the releases.
#
# Before a project is touched its branch is saved as plaitos-before-NEW. On a conflict the script stops in that
# project: resolve it (git status; edit; git add; git rebase --continue), then run the same command again; projects
# already on NEW are skipped. To give up on one: git rebase --abort && git reset --hard plaitos-before-NEW.
#
# At the end the patches in rom-overlay/patches/<project> are exported again from the rebased branches (the previous
# set is kept in work/patches-old-OLD/). Nothing is committed in plait-os and nothing is built: check the patch diff,
# commit, re-extract vendor files if the release updated Pixel firmware (scripts/adevtool-husky.sh), then
# scripts/build-rom.sh.
set -euo pipefail

HERE="$(cd "$(dirname "$0")/.." && pwd)"
SRC="${SRC:-$HOME/grapheneos-2026100600}"
PATCHES="${PATCHES:-$HERE/rom-overlay/patches}"
BRANCH=plaitos

CHECK=0
if [ "${1:-}" = --check ]; then CHECK=1; shift; fi
OLD="${1:?usage: rebase-plaitos.sh [--check] OLD_TAG NEW_TAG}"
NEW="${2:?usage: rebase-plaitos.sh [--check] OLD_TAG NEW_TAG}"
[ "$OLD" != "$NEW" ] || { echo "OLD and NEW are the same tag"; exit 2; }

die() { echo "error: $*" >&2; exit 1; }
say() { echo "==> $*"; }

cd "$SRC"
OLD_REF="refs/remotes/m/refs/tags/$OLD"
NEW_REF="refs/remotes/m/refs/tags/$NEW"

# Projects with our branch
mapfile -t PROJECTS < <(repo forall -c "git show-ref -q --verify refs/heads/$BRANCH && echo \$REPO_PATH" 2>/dev/null | sort)
[ "${#PROJECTS[@]}" -gt 0 ] || die "no project in $SRC has a $BRANCH branch"

# Patch folder name: the project path with / as _ (frameworks/base -> frameworks_base)
dirname_of() { echo "${1//\//_}"; }

say "${#PROJECTS[@]} projects with $BRANCH: $OLD -> $NEW"
# Everything is checked before anything changes
for p in "${PROJECTS[@]}"; do
  g() { git -C "$SRC/$p" "$@"; }
  g rev-parse -q --verify "$NEW_REF" >/dev/null || die "$p has no $NEW_REF: run scripts/sync-grapheneos.sh $NEW first"
  if g merge-base --is-ancestor "$NEW_REF" "$BRANCH"; then continue; fi
  g rev-parse -q --verify "$OLD_REF" >/dev/null || die "$p has no $OLD_REF (was the tree ever synced to $OLD?)"
  g merge-base --is-ancestor "$OLD_REF" "$BRANCH" || die "$p: $BRANCH is not based on $OLD; rebase it by hand"
  gd="$(g rev-parse --absolute-git-dir)"
  if [ -d "$gd/rebase-merge" ] || [ -d "$gd/rebase-apply" ]; then
    die "$p is in the middle of a rebase: finish it (git rebase --continue) or abort it, then run this again"
  fi
  [ -z "$(g status --porcelain --untracked-files=no)" ] || die "$p has uncommitted changes"
done

done_count=0
for p in "${PROJECTS[@]}"; do
  g() { git -C "$SRC/$p" "$@"; }
  if g merge-base --is-ancestor "$NEW_REF" "$BRANCH"; then
    printf '  %-30s already on %s (%s commits)\n' "$p" "$NEW" "$(g rev-list --count "$NEW_REF..$BRANCH")"
    continue
  fi
  n="$(g rev-list --count "$OLD_REF..$BRANCH")"
  if [ "$(g rev-parse "$OLD_REF")" = "$(g rev-parse "$NEW_REF")" ]; then
    printf '  %-30s unchanged upstream; %s commits stay as they are\n' "$p" "$n"
    continue
  fi
  printf '  %-30s %s commits to move\n' "$p" "$n"
  [ "$CHECK" = 1 ] && continue
  g show-ref -q --verify "refs/heads/$BRANCH-before-$NEW" || g branch "$BRANCH-before-$NEW" "$BRANCH"
  g checkout -q "$BRANCH"
  if ! g rebase -q --onto "$NEW_REF" "$OLD_REF" "$BRANCH"; then
    cat >&2 <<EOF

==> Conflict in $p. To go on:
  cd $SRC/$p
  git status                      # the conflicting files
  # fix them, then:  git add <files> && git rebase --continue   (repeat until done)
  $0 $OLD $NEW                    # carries on with the other projects
To drop the attempt for this project:  git rebase --abort && git reset --hard $BRANCH-before-$NEW
EOF
    exit 1
  fi
  m="$(g rev-list --count "$NEW_REF..$BRANCH")"
  [ "$m" = "$n" ] || say "note: $p had $n commits, now $m (some became empty: already in $NEW)"
  done_count=$((done_count + 1))
done

if [ "$CHECK" = 1 ]; then say "Check only: nothing changed."; exit 0; fi

# Every project ends checked out on its branch, so the build uses our commits
for p in "${PROJECTS[@]}"; do git -C "$SRC/$p" checkout -q "$BRANCH"; done

say "Exporting the patches to $PATCHES"
KEEP="$HERE/work/patches-old-$OLD"
for p in "${PROJECTS[@]}"; do
  d="$(dirname_of "$p")"
  if [ -d "$PATCHES/$d" ] && [ ! -d "$KEEP/$d" ]; then mkdir -p "$KEEP"; cp -a "$PATCHES/$d" "$KEEP/"; fi
  rm -rf "${PATCHES:?}/$d"
  git -C "$SRC/$p" format-patch -q --no-numbered -o "$PATCHES/$d" "$NEW_REF..$BRANCH"
done
[ -d "$KEEP" ] && say "The previous patches are in $KEEP"

cat <<EOF

==> Done: $done_count projects rebased onto $NEW.
Next:
  cd $HERE && git status rom-overlay/patches     # check, then commit the new patch set
  scripts/adevtool-husky.sh                      # if $NEW updated Pixel firmware/drivers (read its release notes)
  scripts/build-rom.sh                           # full build (hours), then scripts/flash-rom.sh or an OTA
EOF
