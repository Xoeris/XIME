#!/usr/bin/env bash
# ADR-005: verify XIME Foundation (native/, bindings/) does not reference XIME AFK
# (Android UI/Tools/Terminal modules).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

FAIL=0
DIRS=()
for d in native bindings; do
  [ -d "$d" ] && DIRS+=("$d")
done

if grep -rnE 'Android/XIME\.|xime\.ui|xime\.tools|xime\.terminal' \
    --exclude-dir=build --exclude-dir=.gradle --exclude-dir=bin --exclude-dir=obj --exclude-dir=target --exclude-dir=.git \
    "${DIRS[@]}"; then
  echo "FAIL: Foundation (native/ or bindings/) references XIME AFK layer" >&2
  FAIL=1
fi

if [ "$FAIL" -ne 0 ]; then
  exit 1
fi
echo "OK: XIME Foundation/AFK layering check passed ($ROOT)"
