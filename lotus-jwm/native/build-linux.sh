#!/bin/bash
# Builds JWM's Linux library for this machine (libjwm_x64.so, or libjwm_arm64.so on aarch64) into the given
# folder (target/classes by default): the name io.github.humbleui.jwm.impl.Library loads. The Linux twin of
# build-macos.sh (ADR 0130): the build compiles native/linux and native/shared, where Windows still takes
# JWM 0.4.25's published library. Needs a C++ compiler, a JDK (JAVA_HOME, or the java on PATH) and the X11
# and OpenGL development headers (on Debian/Ubuntu: libx11-dev libxrandr-dev libxcursor-dev libxi-dev
# libgl-dev).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${1:-$HERE/../target/classes}"
if [ -n "${JAVA_HOME:-}" ]; then
  JHOME="$JAVA_HOME"
else
  JAVABIN="$(readlink -f "$(command -v java)")"
  JHOME="$(dirname "$(dirname "$JAVABIN")")"
fi
case "$(uname -m)" in
  aarch64 | arm64) ARCH=arm64 ;;
  *) ARCH=x64 ;;
esac
BUILD="$HERE/../target/native-linux-$ARCH"
mkdir -p "$OUT" "$BUILD"

SOURCES=("$HERE"/linux/cc/*.cc "$HERE"/shared/cc/*.cc "$HERE"/shared/cc/impl/*.cc)
LIB="$OUT/libjwm_$ARCH.so"
# No skip-if-built (as build-macos.sh has): the published library is unpacked into $OUT just before this
# runs, so its timestamp says nothing about whether $LIB is ours. Compiling is seconds.
OBJS=()
PIDS=()
for SRC in "${SOURCES[@]}"; do
  OBJ="$BUILD/$(basename "$SRC").o"
  c++ -std=c++14 -O2 -DNDEBUG -fPIC -fvisibility=default -ffile-prefix-map="$HERE/=" \
    -I"$HERE/shared/cc" -I"$JHOME/include" -I"$JHOME/include/linux" \
    -c "$SRC" -o "$OBJ" &
  OBJS+=("$OBJ")
  PIDS+=($!)
done
for PID in "${PIDS[@]}"; do wait "$PID"; done
c++ -shared "${OBJS[@]}" -o "$LIB" -lX11 -lXrandr -lXcursor -lXi -lGL
