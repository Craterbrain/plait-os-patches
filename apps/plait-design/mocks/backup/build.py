#!/usr/bin/env python3
"""Builds index.html from src.html, inlining the plait-design icons the mock uses (tools/icon-cache)."""
import json, pathlib, re

here = pathlib.Path(__file__).resolve().parent
cache = here.parent.parent / "tools" / "icon-cache"
src = (here / "src.html").read_text()
names = sorted(set(re.findall(r'ic\("([a-z0-9_]+)"', src)) | {n for _, n in []})
# The nav list names icons in a table, not through ic("…")
names = sorted(set(names) | set(re.findall(r'\["([a-z0-9_]+)", "[A-Z]', src)))
icons = {}
for n in names:
    f = cache / f"{n}.svg"
    if not f.exists():
        raise SystemExit(f"no icon {n} in {cache}")
    icons[n] = f.read_text().strip()
(here / "index.html").write_text(src.replace("/*ICONS*/{}", json.dumps(icons)))
print(f"index.html: {len(icons)} icons")
