#!/bin/bash
# Builds JWM's macOS library for arm64 and x86_64 into the given folder (target/classes by default):
# libjwm_arm64.dylib and libjwm_x64.dylib, the names io.github.humbleui.jwm.impl.Library loads.
# Needs Xcode's command line tools and a JDK (JAVA_HOME, or the java on PATH).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-$HERE/../target/classes}"
JHOME="${JAVA_HOME:-$(/usr/libexec/java_home)}"
BUILD="$HERE/../target/native-macos"
mkdir -p "$OUT" "$BUILD"

SOURCES=("$HERE"/macos/cc/*.mm "$HERE"/shared/cc/*.cc "$HERE"/shared/cc/impl/*.cc)
FRAMEWORKS=(AppKit Cocoa CoreData Foundation Metal OpenGL QuartzCore JavaRuntimeSupport)

for ARCH in arm64 x64; do
  CLANG_ARCH=$([ "$ARCH" = x64 ] && echo x86_64 || echo arm64)
  LIB="$OUT/libjwm_$ARCH.dylib"
  NEWEST=$(ls -t "${SOURCES[@]}" "$HERE"/macos/cc/*.hh "$HERE"/shared/cc/*.hh "$HERE"/shared/cc/impl/*.hh "$0" | head -1)
  if [ -f "$LIB" ] && [ "$LIB" -nt "$NEWEST" ]; then
    continue
  fi
  OBJS=()
  PIDS=()
  for SRC in "${SOURCES[@]}"; do
    OBJ="$BUILD/$ARCH-$(basename "$SRC").o"
    xcrun clang++ -arch "$CLANG_ARCH" -mmacosx-version-min=11.0 -std=c++17 -O2 -DNDEBUG -fPIC \
      -fvisibility=default -ffile-prefix-map="$HERE/=" \
      -I"$HERE/shared/cc" -I"$JHOME/include" -I"$JHOME/include/darwin" \
      -c "$SRC" -o "$OBJ" &
    OBJS+=("$OBJ")
    PIDS+=($!)
  done
  for PID in "${PIDS[@]}"; do wait "$PID"; done
  LINK=()
  for F in "${FRAMEWORKS[@]}"; do LINK+=(-framework "$F"); done
  xcrun clang++ -arch "$CLANG_ARCH" -mmacosx-version-min=11.0 -dynamiclib -install_name "@rpath/libjwm_$ARCH.dylib" \
    "${OBJS[@]}" "${LINK[@]}" -o "$LIB"
done
