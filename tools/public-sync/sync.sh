#!/usr/bin/env bash
# ADR-003: XIME Open allowlist sync + scrub (private -> clean snapshot, never edits private tree).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
XIME_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
OUT_DIR="${1:-/tmp/xime-open}"
ALLOWLIST="$SCRIPT_DIR/allowlist.txt"
FORBIDDEN="$SCRIPT_DIR/forbidden.txt"

rm -rf "$OUT_DIR"
mkdir -p "$OUT_DIR"

echo "=== Copying allowlisted paths from $XIME_ROOT -> $OUT_DIR ==="
while IFS= read -r line; do
  line="${line%%#*}"
  line="$(echo "$line" | xargs)"
  [ -z "$line" ] && continue
  if [ ! -e "$XIME_ROOT/$line" ]; then
    echo "WARN: allowlisted path missing: $line" >&2
    continue
  fi
  mkdir -p "$OUT_DIR/$(dirname "$line")"
  cp -a "$XIME_ROOT/$line" "$OUT_DIR/$line"
done < "$ALLOWLIST"

# Remove any .git, bin/, obj/, build/, target/ artifacts and private-only online matchers/Java test refs (ADR-003)
find "$OUT_DIR" \( -name ".git" -o -name "bin" -o -name "obj" -o -name "build" -o -name "target" \) -exec rm -rf {} + 2>/dev/null || true
rm -rf "$OUT_DIR/Windows/XIME/XIME.Media/SpotifyYouTubeMatcher.cs" \
       "$OUT_DIR/Windows/XIME/XIME.Media/SmartLyricsRetriever.cs" \
       "$OUT_DIR/native/tests/java"

echo "=== Scrub 1: File size check (> 5 MB) ==="
LARGE="$(find "$OUT_DIR" -type f -size +5M || true)"
if [ -n "$LARGE" ]; then
  echo "FAIL: files over 5 MB found:" >&2
  echo "$LARGE" >&2
  exit 1
fi
echo "OK: no files over 5 MB"

echo "=== Scrub 2: Forbidden strings ==="
FAIL=0
while IFS= read -r pat; do
  pat="${pat%%#*}"
  pat="$(echo "$pat" | xargs)"
  [ -z "$pat" ] && continue
  if grep -rniF "$pat" "$OUT_DIR"; then
    echo "FAIL: forbidden string '$pat' found in $OUT_DIR" >&2
    FAIL=1
  fi
done < "$FORBIDDEN"
if [ "$FAIL" -ne 0 ]; then
  exit 1
fi
echo "OK: no forbidden strings"

echo "=== Scrub 3: Secret pattern scan ==="
if grep -rnE '(AIza[0-9A-Za-z_-]{30,}|ghp_[0-9A-Za-z]{30,}|sk-[0-9A-Za-z]{20,}|BEGIN (RSA |EC |OPENSSH )?PRIVATE KEY)' "$OUT_DIR"; then
  echo "FAIL: secret pattern found in $OUT_DIR" >&2
  exit 1
fi
echo "OK: secret scan clean"

echo "=== Scrub 4: ADR-001 HENGINE reference check ==="
if grep -rnE '\b(HEngine|HCore|HHAL|HScene|HAPI|HENGINE)\b|\.\./HENGINE|applications/' "$OUT_DIR"; then
  echo "FAIL: HENGINE or applications/ reference found in $OUT_DIR" >&2
  exit 1
fi
echo "OK: XIME Open snapshot ready at $OUT_DIR"
