#!/usr/bin/env bash
# Record or verify the Dialer fixture screenshots without a phone.
set -euo pipefail
cd "$(dirname "$0")/../mocks"
case "${1:-}" in
    "") task=recordRoborazziDebug ;;
    --verify) task=verifyRoborazziDebug ;;
    *) echo "Usage: $0 [--verify]" >&2; exit 2 ;;
esac
python3 sync-dialer-from-tree.py
for landscape in false true; do
    for theme in light dark; do
        ./gradlew ":mock-dialer:$task" "-PdialerTheme=$theme" \
            "-PdialerLandscape=$landscape" --console=plain -q
    done
done
python3 mock-dialer/contact-sheet.py "$@"
./gradlew :mock-dialer:testDebugUnitTest --tests '*TitleContrastTest' \
    -PdialerCheckTitleContrast=true --console=plain -q
