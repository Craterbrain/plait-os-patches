# PlaitOS release rebase checklist

Use this from `~/Projects/plait-os` for a review build. [The December 2026 rebase](rebase-2026121000.md) records the failures behind these checks. Replace the example tags before the next release.

```bash
export SRC="$HOME/grapheneos-2026100600"
OLD=2026111300
NEW=2026121000
MSG_OLD=18
MSG_NEW=19
MSG="$HOME/Projects/plait-messaging"
mkdir -p work
```

**Start the full build only after** the signed base, affected code paths, vendor inputs, staged apps and exported patches have been checked. If a check fails, fix the input and repeat that check before moving on.

## 1. Before sync — establish what must survive

- [ ] Read `scripts/sync-grapheneos.sh`, `scripts/rebase-plaitos.sh`, `scripts/build-rom.sh` and the current release notes. Confirm target device, disk space, memory and running watchdog jobs.
- [ ] Record branch tips, tracked edits and untracked files in the ROM, kernel and app checkouts. Inspect staged kernel prebuilts separately. Back up local changes and verify the copies before replacing anything. The sync uses `--force-sync`.
- [ ] Inventory every local `plaitos` branch before sync. Save the project path, tip and count above the old manifest. The wrapper can stop at the first missing new ref, so its initial dry run alone cannot establish the baseline.

```bash
export OLD_REF="refs/remotes/m/refs/tags/$OLD"
export NEW_REF="refs/remotes/m/refs/tags/$NEW"
audit=$(mktemp -d "$PWD/work/audit-$NEW.XXXXXX")
echo "$audit"
(
  set -euo pipefail
  cd "$SRC"
  repo forall -e -c '
    if git show-ref --verify --quiet refs/heads/plaitos; then
      git merge-base --is-ancestor "$OLD_REF" plaitos || exit 1
      tip=$(git rev-parse plaitos) || exit 1
      count=$(git rev-list --count "$OLD_REF..plaitos") || exit 1
      printf "%s %s %s\n" "$REPO_PATH" "$tip" "$count"
    fi' | LC_ALL=C sort >"$audit/before"
  test -s "$audit/before"
  cat "$audit/before"
)
```

- [ ] Run `scripts/rebase-plaitos.sh --check "$OLD" "$NEW"`. Before sync, only the missing new manifest revision is expected. Resolve missing old refs, dirty trees and unfinished operations now.
- [ ] Compare branch commits with the existing export. Save any patch-only edits separately because re-export rewrites the folders. Check existing backup names before reusing a release number.

- [ ] Inspect the kernel layout and all local branches now, including submodules and names such as `plait-cass`. Identify the ROM’s tracked prebuilt and byte-compare any replacement with its backup. Decide which kernel the review build will use.
- [ ] Run `scripts/check-upstreams.py --all --no-notify`. Confirm the chosen tags, available LocalSend asset and digest, expected Pixel firmware, and whether this release changes the Android SDK or build system.

## 2. Before changing the checkout — verify the target

- [ ] Confirm the manifest remote is GrapheneOS. Fetch the exact tag into Git’s fetch record and verify its signature before `repo init` changes the active manifest. Compare the signer with [GrapheneOS’s allowed signers](https://grapheneos.org/allowed_signers). If a key changed, verify its provenance and fingerprint and use the same trusted configuration for both checks.

```bash
manifest="$SRC/.repo/manifests"
git -C "$manifest" remote get-url origin
git -C "$manifest" fetch --no-tags origin "refs/tags/$NEW" &&
  git -C "$manifest" verify-tag FETCH_HEAD
```

- [ ] Only after verification succeeds, start sync. The wrapper independently verifies the tag again.

```bash
setsid nohup watchdog run -b -n gos-sync -- scripts/sync-grapheneos.sh "$NEW" </dev/null >"work/sync-$NEW.log" 2>&1
watchdog status gos-sync
```

- [ ] Wait for successful completion. Confirm the intended manifest tag, verified signature and successful sync in the job log. A successful watchdog launch only confirms startup.
- [ ] Repeat the dry run. Confirm each project resolves both manifest refs. Separate unchanged revisions from projects that need replay.

## 3. Before replay — predict collisions and silent breakage

- [ ] Run this in the same shell using the saved inventory. It checks that sync preserved each branch and lists files changed by both sides. Disabling rename detection includes the old and new paths of moves. Inspect each nonempty overlap file before replay.

```bash
(
  set -euo pipefail
  export LC_ALL=C
  while read -r project tip count; do
    repo_dir="$SRC/$project"
    prefix="$audit/${project//\//_}"
    current=$(git -C "$repo_dir" rev-parse plaitos)
    [[ "$current" == "$tip" ]] || { echo "Branch changed in $project" >&2; exit 1; }
    git -C "$repo_dir" diff --no-renames --name-only "$OLD_REF" "$NEW_REF" | sort -u >"$prefix.upstream"
    git -C "$repo_dir" diff --no-renames --name-only "$OLD_REF" "$tip" | sort -u >"$prefix.plait"
    comm -12 "$prefix.upstream" "$prefix.plait" >"$prefix.overlap"
    printf '%s — %s patches, %s shared paths\n' "$project" "$count" "$(wc -l <"$prefix.overlap")"
  done <"$audit/before"
)
```

- [ ] For each shared path, compare the upstream diff with the original Plait patch. Write down the upstream invariant, Plait behavior and verification step before editing. Inspect intermediate commits too when a later patch reverses an earlier change.
- [ ] Check these dependencies even when the two sides edited different files. A clean text merge can still leave a broken caller.

| Upstream change to look for | Check before replay |
|---|---|
| Build targets, fsgen or product configuration | Compare `script/build-releases` and `script/finalize.sh` with local, public and Crave wrappers. Confirm lunch product, boot images, ZIP locations and default tag. |
| Soong bootstrap types or module lists | Trace environment parsing through the memory helper and check module registration before starting adevtool. |
| Framework API or policy changes | Review public and test API visibility, hidden annotations, new arguments, display routing, freezer reasons and permission checks. Search Plait callers of deleted symbols. |
| SystemUI and app refactors | Follow moved resources, injected factories, direct dependencies, generated constants and test constructors. Check both notification views, battery renderers and Launcher icon paths. |
| Files, network or kernel concurrency changes | Compare observer locking, cache order, VPN routes and frequency-cache ownership. Establish which implementation owns each operation and identify tests before removing duplicate code. |

**How to prioritize the report.** The December inventory had 318 patches and 293 shared paths across 16 projects. A shared path indicates possible overlap. Git may still merge it cleanly. Start with deleted files, permission and routing changes, and build definitions. Then check the largest groups. In December, frameworks/base, DocumentsUI, Settings and Launcher3 accounted for 258 of those paths.

## 4. Replay with the decisions recorded

- [ ] Run `scripts/rebase-plaitos.sh "$OLD" "$NEW"`. Verify `plaitos-before-$NEW` exists for moved projects and keep `work/patches-old-$OLD/`.
- [ ] At each stop, read `git status`, `git rebase --show-current-patch`, the original exported patch and the upstream change to the affected file. Use the project’s manifest refs in the command below.

```bash
git log -p "refs/remotes/m/refs/tags/$OLD..refs/remotes/m/refs/tags/$NEW" -- path/to/file
```

- [ ] Preserve upstream safety checks, lifecycle, threading, permissions, resource ownership and API contracts. Trace Plait behavior through all callers, alternate UI paths, constructors and tests. Check replacements for deleted files and renamed symbols.
- [ ] Record project, patch, upstream change, intended behavior, resolution and evidence. Document superseded hunks. Flag uncertain behavior as `QUESTION FOR USER` before dropping anything.
- [ ] Stage only resolved files with `git add -- <paths>`, inspect `git diff --cached`, then `git rebase --continue`. Finish the project and rerun the same wrapper from PlaitOS. It skips projects already on the new base.
- [ ] Compare old and new ordered subjects and review `git range-diff` for moved branches. Account for every count change. Check that each patch folder maps to the right project in `scripts/crave/apply-patches.sh`.

## 5. Before vendor extraction — validate the complete tree

- [ ] Check all inventory projects are on the expected branch and contain the new revision. Confirm no unresolved index entries or partial rebases remain. Check that every overlay module referenced by the new product still exists, including DocumentsUI. Resolve missing modules before downloading factory images.

- [ ] Identify the kernel checkout layout. For repo, inspect branches and manifest-relative logs with `repo forall`. For Git, inspect `git submodule status --recursive`, each branch and commits above the pinned gitlinks. Include custom names such as `plait-cass` and detached local edits.
- [ ] Back up changed branches and working diffs. Verify the new kernel tag, replay local work onto the new pinned revisions, compare preserved edits and follow `~/kernel-work/kbuild.sh` and `build-*.sh`. Record build and module-signing results separately from which kernel the ROM uses.
- [ ] Compare firmware IDs, vendor definitions and adevtool revisions. If changed, finish all ROM rebases before running `scripts/adevtool-husky.sh`. The wrapper scopes `PLAIT_MEM_BUDGET=off` to extraction because stderr can fail adevtool. Confirm the generated vendor version matches the requested release.

## 6. Before app replay — check dependencies and release inputs

- [ ] Check the Messaging working tree, including ignored build outputs that could collide with newly tracked files. Preserve local work. Verify the old tag is an ancestor of `plaitos` and the backup name is unused. Fetch the target without changing the branch.

```bash
git -C "$MSG" fetch https://github.com/GrapheneOS/Messaging.git "refs/tags/$MSG_NEW:refs/tags/$MSG_NEW"
git -C "$MSG" diff --stat "$MSG_OLD" "$MSG_NEW"
```

- [ ] Compare the incoming version code with the last staged APK. Inspect SDK minor level, dependency verification metadata, shared design dependencies and changes to composer requirements, link handling, row colors and accessibility test tags. Plan how the Plait behavior will be tested.
- [ ] Save the branch before replay. Stop if backup creation fails.

```bash
git -C "$MSG" branch "plaitos-before-$MSG_NEW" plaitos &&
git -C "$MSG" rebase --onto "$MSG_NEW" "$MSG_OLD" plaitos
```

- [ ] Resolve conflicts as above. Check version code progression, shared-library SDK and verified dependencies, scheduled-send SIM requirements, attachment actions, privacy controls and exact UI test expectations.
- [ ] Update `MESSAGING_TAG` in `../plait-os-patches/build-apps.sh` and `MESSAGING_BASE` in `scripts/publish-all.sh`. Search both repositories for active old pins, mirrored scripts and build instructions. Preserve historical records.
- [ ] Run `(cd "$MSG" && ./gradlew :app:testDebugUnitTest)`, record totals and run `scripts/stage-messaging.sh`. Verify package, version name and version code with `aapt2 dump badging`.
- [ ] Check the LocalSend release tag and exact Android arm64v8 APK name in the GitHub release API. Copy that asset’s published SHA-256 into `rom-overlay/vendor/plait/localsend/fetch.sh` with the version. Run the script and compare `sha256sum` with the published digest.

## 7. Before the full build — compile affected modules and prove the export

- [ ] Confirm the release profile, current staged apps and vendor files. Check available module names in the new tree. Start with build graph analysis, then compile affected modules using the release profile. This example covers the December failures. Adjust targets for the actual patch set and include the current public and test API checks when framework declarations change.

```bash
scripts/build.sh release m nothing &&
  scripts/build.sh release m services SystemUI DocumentsUI Launcher3QuickStep
```

- [ ] Resolve any graph, API, resource or compilation errors before starting packaging. Keep release hardening and dependency checks enabled. Record the fix in its ROM project and rerun the affected target.


- [ ] After the last ROM fix, rerun `scripts/rebase-plaitos.sh "$OLD" "$NEW"` to re-export. Review new files as well as tracked diffs. Confirm the built source has no unexported tracked changes.
- [ ] Use a fresh, disposable checkout of each patched project. The Bash block below follows the current map format. It stops if the folder list differs. Keep the worktree path for inspection.

```bash
(
  set -euo pipefail
  clean=$(mktemp -d "$PWD/work/clean-$NEW.XXXXXX")
  echo "$clean"
  sed -nE 's/^  \[([^]]+)\]=(.*)$/\1 \2/p' scripts/crave/apply-patches.sh >"$clean/map"
  test -s "$clean/map"
  diff <(ls -1 rom-overlay/patches | sort) <(cut -d' ' -f1 "$clean/map" | sort)
  while read -r folder project; do
    git -C "$SRC/$project" worktree add -q --detach "$clean/$project" "refs/remotes/m/refs/tags/$NEW"
  done <"$clean/map"
  scripts/crave/apply-patches.sh --check rom-overlay/patches "$clean"
  scripts/crave/apply-patches.sh rom-overlay/patches "$clean"
  while read -r folder project; do
    expected=$(git -C "$SRC/$project" rev-parse 'plaitos^{tree}')
    actual=$(git -C "$clean/$project" rev-parse 'HEAD^{tree}')
    [[ "$expected" == "$actual" ]] || { echo "Mismatch $project" >&2; exit 1; }
  done <"$clean/map"
  echo "All exported trees match"
)
```

- [ ] Confirm expected patch count, zero unexplained skips and identical tree hashes. `--check` only lists planned applications. The second invocation applies them. Repeat after any further fix.
## 8. Full release build and artifact verification

- [ ] Run `scripts/build-rom.sh --check`. After it passes, launch a full release build. The default signing path generates an OTA, so use `--skip-sign` for this review.

```bash
setsid nohup watchdog run -b -n rom-build -- scripts/build-rom.sh --skip-sign </dev/null >"work/build-$NEW.log" 2>&1
watchdog status rom-build
```

- [ ] Wait for the job result. Save the first actionable errors from `$SRC/out/error.log` and the watchdog log before retrying. Check public and test API visibility, direct Soong dependencies, moved resources, Java and Kotlin signatures and generated build constants. Preserve hardening and checks.
- [ ] Record each cause and fix. Include ROM changes in the corresponding `plaitos` branch so format-patch sees them. Restage changed apps. Repeat the affected module checks and the clean export comparison after source fixes. Rebuild until the wrapper completes, including archive collection and Updater verification.

- [ ] Test both ZIPs with `unzip -tq`. Read `SYSTEM/build.prop` inside target files, verify build ID and incremental number, boot and vendor boot images, Updater configuration and packaged app versions. Compare LocalSend bytes. For repackaged Messaging compare APK entries including DEX and resources.
- [ ] Run `scripts/check-upstreams.py --all --no-notify`. Record pins, checker output, build number, artifact paths, conflicts, kernel selection, vendor extraction, app tests and patch evidence. Distinguish build verification from device testing.
- [ ] Review each repository’s status. Flag uncommitted Messaging fixes because publishing reads HEAD. Leave commits in review repositories, publishing, signing, OTA generation and device operations outside this review.
