#!/usr/bin/env bash
# Resolve the single release APK produced by Gradle for the expected package.
set -euo pipefail
python3 - "$1" "$2" <<'PYTHON'
import json
import sys
from pathlib import Path

directory = Path(sys.argv[1])
metadata = json.loads((directory / "output-metadata.json").read_text())
if metadata["applicationId"] != sys.argv[2] or len(metadata["elements"]) != 1:
    raise SystemExit(f"Expected one release APK for {sys.argv[2]} in {directory}")
print(directory / metadata["elements"][0]["outputFile"])
PYTHON
