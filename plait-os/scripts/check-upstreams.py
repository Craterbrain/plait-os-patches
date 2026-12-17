#!/usr/bin/env python3
"""Flags upstream release bumps for the projects PlaitOS builds on (GrapheneOS, KDE Connect, Messaging, Tailscale, DAVx5,
LocalSend, Shizuku, libghostty-vt; the list is upstreams.json beside this script's folder).

For each upstream: our pinned version (read from the file that holds it) and the newest release (git tags, a GitHub
release or Maven metadata). A newer release than the pin is a bump. Each new release is announced once (on the phone
through AVS's notify, and on stdout); the state is in ~/.local/state/plait-upstreams/seen.json. Run daily by the
plait-upstreams.timer user unit; run by hand any time.

usage: scripts/check-upstreams.py [--all] [--quiet] [--no-notify]
  --all        print every upstream, not only bumps
  --quiet      print nothing unless there is a bump or an error
  --no-notify  don't send the phone notification (and don't mark bumps as announced)
"""
import json, os, re, subprocess, sys, urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
LIST = HERE / "upstreams.json"
STATE = Path.home() / ".local/state/plait-upstreams/seen.json"
AVS = Path.home() / "Documents/agent-view-send"


def expand(p: str) -> str:
    return os.path.expanduser(p)


def vkey(v: str):
    """Sort key for versions: numbers compare as numbers (1.10 > 1.9; 2026121000 > 2026111300)."""
    return [int(x) if x.isdigit() else x for x in re.split(r"[.\-_]", v)]


def run(cmd: list[str], timeout: int = 60) -> str:
    return subprocess.run(cmd, capture_output=True, text=True, timeout=timeout, check=True).stdout


def pinned(u: dict) -> tuple[str | None, str]:
    """(version or None, kind): kind 'version', 'commit' or 'none'."""
    p = u["pin"]
    if "note" in p:
        return None, "none"
    if "cmd" in p:
        return run(["bash", "-c", expand(p["cmd"])]).strip(), "version"
    text = Path(expand(p["file"])).read_text()
    m = re.search(p["regex"], text, re.M)
    if not m:
        raise ValueError(f"pin not found in {p['file']}")
    return m.group(1), p.get("kind", "version")


def latest(u: dict) -> str:
    l = u["latest"]
    if "git_tags" in l:
        out = run(["git", "ls-remote", "--tags", "--refs", l["git_tags"]], timeout=90)
        tags = [line.split("refs/tags/", 1)[1] for line in out.splitlines() if "refs/tags/" in line]
        tags = [t for t in tags if re.search(l["match"], t)]
        if not tags:
            raise ValueError("no matching tags")
        v = max(tags, key=lambda t: vkey(re.sub(l.get("strip", "^$"), "", t)))
    elif "github_release" in l:
        v = json.loads(run(["gh", "api", f"repos/{l['github_release']}/releases/latest"]))["tag_name"]
    elif "maven" in l:
        with urllib.request.urlopen(l["maven"].rstrip("/") + "/maven-metadata.xml", timeout=30) as r:
            m = re.search(r"<release>([^<]+)</release>", r.read().decode())
        if not m:
            raise ValueError("no <release> in maven-metadata.xml")
        v = m.group(1)
    else:
        raise ValueError("unknown latest source")
    return re.sub(l.get("strip", "^$"), "", v)


def notify(title: str, text: str) -> bool:
    try:
        sys.path.insert(0, str(AVS))
        from avs import core
        return core.notify(core.load_config(create=False), title, text)
    except Exception as e:
        print(f"(phone notification failed: {e})", file=sys.stderr)
        return False


def main() -> int:
    args = set(sys.argv[1:])
    show_all, quiet, send = "--all" in args, "--quiet" in args, "--no-notify" not in args
    ups = json.loads(LIST.read_text())["upstreams"]
    try:
        seen = json.loads(STATE.read_text())
    except (OSError, ValueError):
        seen = {}
    bumps, errors = [], []
    for u in ups:
        name = u["name"]
        try:
            pin, kind = pinned(u)
            new = latest(u)
        except Exception as e:
            errors.append(f"{name}: {e}")
            continue
        if kind == "version":
            bump = vkey(new) > vkey(pin)
        else:  # a commit pin, or nothing built yet: no version to compare, so each release after the first run is a flag
            if seen.get(name) is None:
                seen[name] = new  # first run: remember the current release, flag the next one
            bump = new != seen[name]
        line = f"{name}: pinned {pin or '-'} · newest {new}"
        if bump:
            fresh = seen.get(name) != new
            bumps.append((name, pin, new, u["used_by"], fresh))
            if not quiet or fresh:
                print(("NEW  " if fresh else "BUMP ") + line + f"\n     used by: {u['used_by']}")
        elif show_all:
            print("ok   " + line)
    for e in errors:
        print("ERROR " + e, file=sys.stderr)
    fresh = [b for b in bumps if b[4]]
    if fresh and send:
        text = "; ".join(f"{n} {p or '-'} -> {v}" for n, p, v, _, _ in fresh)
        if notify("Upstream release bump", text):
            for n, _, v, _, _ in fresh:
                seen[n] = v
    STATE.parent.mkdir(parents=True, exist_ok=True)
    STATE.write_text(json.dumps(seen, indent=1, sort_keys=True))
    if not bumps and not errors and not quiet:
        print("all upstreams are at their newest release")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
