#!/bin/sh
# Builds libxime_motion.so into the directory given (default: next to this script).
set -e
here=$(dirname "$(readlink -f "$0")")
out=${1:-$here}
mkdir -p "$out"
${CC:-cc} -O3 -shared -fPIC -fvisibility=hidden "$here/xime_motion.c" -o "$out/libxime_motion.so" -lm
