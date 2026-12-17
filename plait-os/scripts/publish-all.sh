#!/usr/bin/env bash
# Commits every PlaitOS repo and gets it onto GitHub:
#   1. commits any uncommitted work in each repo below (one commit per repo, MESSAGE or a dated default);
#   2. pushes the repos that have their own GitHub remote (Angel Launcher), and pins Angel's new commit as the
#      apps/angel-launcher submodule;
#   3. copies everything else, from each repo's committed state (never build output or untracked files), into the
#      public repo ~/Projects/plait-os-patches, laid out as its README describes:
#        plait-os rom-overlay/patches/<repo>   -> <repo>/            (patch series, one folder per source repo)
#        plait-os rom-overlay/vendor/plait     -> vendor/plait/      (no APKs or tunnel binaries: build-apps.sh makes them)
#        plait-os scripts/crave/*.sh           -> apply-patches.sh, crave-build.sh
#        plait-os apps/calendar                -> apps/plait-calendar/
#        plait-os scripts docs branding release README.md -> plait-os/   (the maintainer's own tooling; not mocks/research)
#        each app repo in APPS                 -> apps/<repo>/ (minus EXPORT_SKIP)
#        plait-messaging (on GrapheneOS tag 19) -> apps/plait-messaging/ as one squashed patch
#        plait-tailscale (on Tailscale 6dce0b211) -> apps/plait-tailscale/ as a patch series
#      Files that exist only in the public repo (LICENSE, .gitignore) are kept;
#   4. checks the result (commit identity, no key files, no private strings, no huge files), then commits and pushes it.
#
# Private strings: one per line (grep -E) in ~/.config/plait-publish/deny.txt, a file that stays on this machine
# (your real email, home hostnames, ...). Any match in what would be published stops the run.
#
# usage: scripts/publish-all.sh [-m MESSAGE] [--dry-run] [--no-push]
#   --dry-run  commit nothing, push nothing: show what each repo would commit and the public repo's diff
#   --no-push  commit everything (including the public repo) but push nothing
set -euo pipefail

P="$HOME/Projects"
OS="$P/plait-os"
PUB="$P/plait-os-patches"
IDENTITY="58347640+Craterbrain@users.noreply.github.com"
DENY="$HOME/.config/plait-publish/deny.txt"
MAX_MB=50

OWN_REMOTE=(angel-launcher)                                    # pushed to github.com/Craterbrain/<name>
APPS=(plait-backup plait-broker plait-design plait-shares loudness-boost plait-music plait-listen plait-battery-lab plait-connect)
# Tracked files left out of the public copy: Connect's review screenshots (36 MB) and KDE's public debug keystore
declare -A EXPORT_SKIP=([plait-connect]="docs/shots debug.keystore")
MESSAGING_BASE=19
TAILSCALE_BASE=6dce0b211
ALL=(plait-os "${OWN_REMOTE[@]}" "${APPS[@]}" plait-messaging plait-tailscale)

msg="" dry=0 push=1
while (($#)); do
  case "$1" in
    -m) msg="$2"; shift 2 ;;
    --dry-run) dry=1; shift ;;
    --no-push) push=0; shift ;;
    *) echo "usage: $0 [-m MESSAGE] [--dry-run] [--no-push]" >&2; exit 2 ;;
  esac
done
[[ -n "$msg" ]] || msg="Work in progress, $(date +%F)"
say() { printf '\n== %s\n' "$*"; }
die() { printf 'publish-all: %s\n' "$*" >&2; exit 1; }
# Run by Claude Code: CLAUDE_SESSION_URL adds its attribution lines to the commits
trailer=""
if [[ -n "${CLAUDE_SESSION_URL:-}" ]]; then
  trailer=$'\n\nCo-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>\nClaude-Session: '"$CLAUDE_SESSION_URL"
fi
[[ -z "$(git -C "$PUB" status --porcelain)" ]] || die "plait-os-patches has uncommitted changes: commit or clean them first"

# ---- 1. every repo: right identity, then commit what is uncommitted ----
for r in "${ALL[@]}" plait-os-patches; do
  d="$P/$r"; [[ -d "$d/.git" ]] || die "$d is not a git repo"
  [[ "$(git -C "$d" config user.email)" == "$IDENTITY" ]] || die "$r: git user.email is not the Craterbrain noreply address"
done
for r in "${ALL[@]}"; do
  d="$P/$r"
  [[ -z "$(git -C "$d" status --porcelain)" ]] && continue
  say "$r: uncommitted work"
  git -C "$d" status --short
  ((dry)) && continue
  git -C "$d" add -A
  big=$(git -C "$d" diff --cached --name-only -z --diff-filter=d | xargs -0 -r -I{} find "$d/{}" -maxdepth 0 -type f -size +${MAX_MB}M 2>/dev/null || true)
  [[ -z "$big" ]] || { git -C "$d" reset -q; die "$r: files over ${MAX_MB} MB would be committed: $big"; }
  git -C "$d" commit -q -m "$msg$trailer"
  git -C "$d" log --oneline -1
done

# ---- 2. repos with their own remote ----
for r in "${OWN_REMOTE[@]}"; do
  d="$P/$r"
  url=$(git -C "$d" remote get-url origin)
  [[ "$url" == https://github.com/Craterbrain/* ]] || die "$r: origin is $url, not a Craterbrain repo"
  bad=$(git -C "$d" log --format='%ae%n%ce' '@{u}..HEAD' | grep -v -x -F "$IDENTITY" || true)
  [[ -z "$bad" ]] || die "$r: unpushed commits by another identity: $(sort -u <<<"$bad" | tr '\n' ' ')"
  n=$(git -C "$d" rev-list --count '@{u}..HEAD')
  say "$r: $n commit(s) to push"
  ((dry || !push)) || ((n == 0)) || git -C "$d" push -q
done

# ---- 3. export into the public repo ----
work=$(mktemp -d)
restore() {  # a dry run, or a run that stopped part way, leaves the public repo as it was
  git -C "$PUB" reset -q; git -C "$PUB" checkout -q -- .; git -C "$PUB" clean -qfd; git -C "$PUB" submodule update -q
}
done_ok=0
trap 'rm -rf "$work"; ((done_ok)) || restore' EXIT
tracked() { mkdir -p "$work/$1"; git -C "$P/$1" archive HEAD ${2:-} | tar -x -C "$work/$1"; }
keep=(--filter='P LICENSE' --filter='P .gitignore')
sync() { mkdir -p "$2"; rsync -a --delete "${keep[@]}" "${@:3}" "$1/" "$2/"; }

tracked plait-os "rom-overlay scripts docs branding release README.md apps/calendar"
src="$work/plait-os"
for p in "$src"/rom-overlay/patches/*/; do
  name=$(basename "$p")
  sync "$p" "$PUB/$name"
  grep -q "$name" "$PUB/apply-patches.sh" || echo "WARNING: $name is not mapped in apply-patches.sh (add it to scripts/crave/apply-patches.sh)"
done
for p in "$PUB"/*/; do
  name=$(basename "$p")
  [[ "$name" == *_* && ! -d "$src/rom-overlay/patches/$name" ]] && echo "WARNING: $name/ is no longer in plait-os rom-overlay/patches"
done
sync "$src/rom-overlay/vendor/plait" "$PUB/vendor/plait" --exclude='*.apk' --exclude='/tunnels/tailscaled' --exclude='/tunnels/plait-tunnels' \
  --exclude='/bootanimation/*.zip'   # the boot animation: ignored in plait-os, kept in git in the public repo
cp "$src/scripts/crave/apply-patches.sh" "$src/scripts/crave/crave-build.sh" "$PUB/"
sync "$src/apps/calendar" "$PUB/apps/plait-calendar"
mkdir -p "$work/tooling"; (cd "$src" && cp -r scripts docs branding release README.md "$work/tooling/")
sync "$work/tooling" "$PUB/plait-os"

for r in "${APPS[@]}"; do
  tracked "$r"
  for skip in ${EXPORT_SKIP[$r]:-}; do rm -rf "$work/$r/$skip"; done
  sync "$work/$r" "$PUB/apps/$r"
done

# Plait Messages: everything since GrapheneOS's tag, as one patch (dated by the last commit, so reruns are stable)
m="$P/plait-messaging"
base=$(git -C "$m" rev-parse -q --verify "$MESSAGING_BASE^{commit}") || die "plait-messaging: no tag $MESSAGING_BASE"
ver=$(grep -oP 'versionName = "\K[^"]+' "$m/app/build.gradle.kts")
when=$(git -C "$m" log -1 --format=%aD)
body=$(git -C "$m" log --reverse --format='- %s' "$MESSAGING_BASE..HEAD")
squash=$(GIT_AUTHOR_DATE="$when" GIT_COMMITTER_DATE="$when" git -C "$m" commit-tree "HEAD^{tree}" -p "$base" \
  -m "Plait Messages $ver: PlaitOS changes on GrapheneOS Messaging $MESSAGING_BASE" -m "$body")
rm -f "$PUB"/apps/plait-messaging/*.patch
git -C "$m" format-patch -q -1 "$squash" -o "$PUB/apps/plait-messaging"

# System tunnels: the patch series on upstream Tailscale
t="$P/plait-tailscale"
rm -f "$PUB"/apps/plait-tailscale/*.patch
git -C "$t" format-patch -q "$TAILSCALE_BASE..HEAD" -o "$PUB/apps/plait-tailscale"

# Angel Launcher: pin the submodule at the commit now on GitHub
for r in "${OWN_REMOTE[@]}"; do
  sub="$PUB/apps/$r"; [[ -e "$sub/.git" ]] || git -C "$PUB" submodule update -q --init "apps/$r"
  git -C "$sub" fetch -q origin
  head=$(git -C "$P/$r" rev-parse HEAD)
  if git -C "$sub" cat-file -e "$head^{commit}" 2>/dev/null; then git -C "$sub" checkout -q "$head"
  else echo "WARNING: $r $head is not on GitHub yet; the submodule stays where it was"; fi
done

# ---- 4. check and publish ----
git -C "$PUB" add -A
files=$(git -C "$PUB" diff --cached --name-only --diff-filter=ACMR)
if [[ -z "$(git -C "$PUB" diff --cached --name-only)" ]]; then
  done_ok=1; say "plait-os-patches: nothing new to copy"
  if ((push && !dry)) && (($(git -C "$PUB" rev-list --count '@{u}..HEAD'))); then git -C "$PUB" push -q; echo "pushed plait-os-patches"; fi
  exit 0
fi
keys=$(grep -iE '\.(p12|jks|keystore|pk8|pem|key|der)$|keystore\.properties|(^|/)\.env$' <<<"$files" || true)
[[ -z "$keys" ]] || { git -C "$PUB" reset -q; die "key-like files would be published: $keys"; }
priv=$(git -C "$PUB" diff --cached -U0 | grep '^+' | grep -nE 'BEGIN [A-Z ]*PRIVATE KEY|/home/[a-z]+/plait-keys/[^ "]*\.(pk8|pem|p12)' || true)
[[ -z "$priv" ]] || { git -C "$PUB" reset -q; die "private key material would be published:"$'\n'"$priv"; }
if [[ -s "$DENY" ]]; then
  hit=$(git -C "$PUB" diff --cached -U0 | grep '^+' | grep -iEf <(grep -v '^\s*\(#\|$\)' "$DENY") | head -5 || true)
  [[ -z "$hit" ]] || { git -C "$PUB" reset -q; die "a private string from $DENY would be published:"$'\n'"$hit"; }
else
  echo "WARNING: no $DENY, so private strings were not checked"
fi
big=$(cd "$PUB" && xargs -r -d '\n' -I{} find {} -maxdepth 0 -type f -size +${MAX_MB}M <<<"$files" 2>/dev/null || true)
[[ -z "$big" ]] || { git -C "$PUB" reset -q; die "files over ${MAX_MB} MB: $big"; }

say "plait-os-patches"
git -C "$PUB" diff --cached --stat | tail -15
if ((dry)); then echo "(dry run: nothing committed)"; exit 0; fi
done_ok=1
git -C "$PUB" commit -q -m "Sync from the PlaitOS repos: $msg$trailer"
git -C "$PUB" log --oneline -1
if ((push)); then git -C "$PUB" push -q; echo "pushed plait-os-patches"; fi
