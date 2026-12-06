#!/bin/bash
# Builds AccessKit's C library, pinned to release 0.23.2, as the one file the screen reader bridge loads
# (lotus.desktop.AccessKit): libaccesskit.dylib on macOS, libaccesskit.so on Linux, accesskit.dll on Windows.
#   lotus-desktop/native/build-accesskit.sh <output file> [rust target, e.g. aarch64-apple-darwin]
# Needs git and Rust (cargo, rustc 1.87 or newer); the crates come from crates.io at the versions the release's
# Cargo.lock names. A file already built from this pin is kept.
set -euo pipefail
OUT=${1:?output file}
TARGET=${2:-}
TAG=0.23.2
COMMIT=99023c87eca49531a8e1efc4657e35779257a463
STAMP="$OUT.$COMMIT${TARGET:+.$TARGET}"
if [ -f "$OUT" ] && [ -f "$STAMP" ]; then
  exit 0
fi
WORK="${ACCESSKIT_WORK:-$(mktemp -d)}"
[ -n "${ACCESSKIT_WORK-}" ] || trap 'rm -rf -- "$WORK"' EXIT
SRC="$WORK/accesskit-c"
if [ ! -d "$SRC/.git" ]; then
  git -c advice.detachedHead=false clone -q --depth 1 --branch "$TAG" https://github.com/AccessKit/accesskit-c.git "$SRC"
fi
[ "$(git -C "$SRC" rev-parse HEAD)" = "$COMMIT" ] || { echo "accesskit-c $TAG is not $COMMIT" >&2; exit 1; }
ARGS=(build --release --locked --lib)
[ -z "$TARGET" ] || { rustup target add "$TARGET" >/dev/null 2>&1 || true; ARGS+=(--target "$TARGET"); }
(cd "$SRC" && CARGO_TARGET_DIR="$WORK/target" CARGO_PROFILE_RELEASE_DEBUG=false CARGO_PROFILE_RELEASE_STRIP=symbols \
  cargo "${ARGS[@]}")
BUILT="$WORK/target/${TARGET:+$TARGET/}release"
case "${TARGET:-$(uname -s)}" in
  *apple*|Darwin) LIB="$BUILT/libaccesskit.dylib" ;;
  *windows*|MINGW*|MSYS*|CYGWIN*) LIB="$BUILT/accesskit.dll" ;;
  *) LIB="$BUILT/libaccesskit.so" ;;
esac
mkdir -p "$(dirname "$OUT")"
cp "$LIB" "$OUT"
case "$OUT" in *.dylib) install_name_tool -id "@rpath/libaccesskit.dylib" "$OUT" 2>/dev/null || true ;; esac
rm -f -- "$OUT".*[0-9a-f]* 2>/dev/null || true
touch "$STAMP"
