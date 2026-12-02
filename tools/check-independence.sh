#!/usr/bin/env bash
# ADR-001: verify XIME has no dependency on HENGINE or applications/.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

FAIL=0
DIRS=()
for d in native bindings windows android; do
  [ -d "$d" ] && DIRS+=("$d")
done

if [ "${#DIRS[@]}" -eq 0 ]; then
  echo "ERROR: no XIME source directories found under $ROOT" >&2
  exit 1
fi

if grep -rnE '\b(HEngine|HCore|HHAL|HScene|HAPI|HENGINE)\b|\.\./HENGINE|applications/' \
    --exclude-dir=build --exclude-dir=.gradle --exclude-dir=bin --exclude-dir=obj --exclude-dir=target --exclude-dir=.git \
    "${DIRS[@]}"; then
  echo "FAIL: forbidden HENGINE or applications/ reference found in XIME" >&2
  FAIL=1
fi

if [ "$FAIL" -ne 0 ]; then
  exit 1
fi
echo "OK: XIME independence check passed ($ROOT)"
