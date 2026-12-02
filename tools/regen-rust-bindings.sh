#!/usr/bin/env bash
# Regenerates or checks bindings/rust/xime-sys/src/bindings.rs against bindings/c/include/XIME/.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
HEADER_CORE="$ROOT/bindings/c/include/XIME/xime.h"
OUT="$ROOT/bindings/rust/xime-sys/src/bindings.rs"

if ! command -v bindgen >/dev/null 2>&1; then
  echo "bindgen CLI not installed; checking XIME_ABI_VERSION_MAJOR/MINOR consistency instead."
  H_MAJ="$(grep -E '^#define XIME_ABI_VERSION_MAJOR ' "$HEADER_CORE" | awk '{print $3}' | tr -d 'u')"
  H_MIN="$(grep -E '^#define XIME_ABI_VERSION_MINOR ' "$HEADER_CORE" | awk '{print $3}' | tr -d 'u')"
  R_MAJ="$(grep -E '^pub const XIME_ABI_VERSION_MAJOR:' "$OUT" | awk '{print $6}' | tr -d ';')"
  R_MIN="$(grep -E '^pub const XIME_ABI_VERSION_MINOR:' "$OUT" | awk '{print $6}' | tr -d ';')"
  if [ "$H_MAJ" != "$R_MAJ" ] || [ "$H_MIN" != "$R_MIN" ]; then
    echo "FAIL: ABI version drift: header=${H_MAJ}.${H_MIN} vs rust=${R_MAJ}.${R_MIN}" >&2
    exit 1
  fi
  echo "OK: Rust bindings match header ABI ${H_MAJ}.${H_MIN}"
  exit 0
fi

TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT
bindgen "$HEADER_CORE" \
  --allowlist-function 'xime_.*' \
  --allowlist-type 'xime_.*' \
  --allowlist-var 'XIME_.*' \
  -- -I"$ROOT/bindings/c/include" > "$TMP"

if [ "${1:-}" = "--check" ]; then
  diff -u "$OUT" "$TMP"
  echo "OK: checked-in bindings match headers"
else
  cp "$TMP" "$OUT"
  echo "Updated $OUT"
fi
