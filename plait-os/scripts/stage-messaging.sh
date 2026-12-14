#!/usr/bin/env bash
# Build Plait Messages for import and signing by the ROM build.
set -euo pipefail
here="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="${PLAIT_MESSAGING_SRC:-$HOME/Projects/plait-messaging}"
(cd "$source_dir" && ./gradlew :app:assembleRelease)
release_dir="$source_dir/app/build/outputs/apk/release"
apk="$(python3 - "$release_dir" <<'PYTHON'
import json
import sys
from pathlib import Path

directory = Path(sys.argv[1])
metadata = json.loads((directory / "output-metadata.json").read_text())
if metadata["applicationId"] != "com.android.messaging" or len(metadata["elements"]) != 1:
    raise SystemExit("Expected one release APK for com.android.messaging")
print(directory / metadata["elements"][0]["outputFile"])
PYTHON
)"
install -m 644 "$apk" "$here/rom-overlay/vendor/plait/messaging/PlaitMessaging.apk"
