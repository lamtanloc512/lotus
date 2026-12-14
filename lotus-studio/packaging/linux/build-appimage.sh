#!/bin/bash
# Builds LotusStudio-<version>-linux-<arch>.AppImage on Linux (x86_64 or aarch64, the machine's own) from the built app:
#   mvn -q -pl lotus-studio -am install -DskipTests && lotus-studio/packaging/linux/build-appimage.sh target/dist
# Needs appimagetool on the PATH or in $APPIMAGETOOL (https://github.com/AppImage/appimagetool); without it the
# AppDir is left in the output folder, and ./LotusStudio.AppDir/AppRun runs it as the AppImage would.
# The AppImage carries its own Java runtime; the system gives OpenGL and EGL (libgl1, libegl1), as for any desktop app.
set -euo pipefail
OUT=${1:-target/dist}
HERE="$(cd "$(dirname "$0")" && pwd)"
VERSION=0.1.7
ARCH=$(uname -m)
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

IMAGE=$("$HERE/../app-image.sh" "$WORK/image" | tail -1)
APPDIR="$WORK/LotusStudio.AppDir"
mkdir -p "$APPDIR/usr/lib" "$APPDIR/usr/share/applications" "$APPDIR/usr/share/icons/hicolor/256x256/apps"
rm -f -- "$IMAGE/install.sh"
mv "$IMAGE" "$APPDIR/usr/lib/lotus-studio"
cp "$HERE/AppRun" "$APPDIR/AppRun"
cp "$HERE/lotus-studio.desktop" "$APPDIR/lotus-studio.desktop"
cp "$HERE/lotus-studio.desktop" "$APPDIR/usr/share/applications/"
cp "$HERE/lotus-studio.png" "$APPDIR/lotus-studio.png"
cp "$HERE/lotus-studio.png" "$APPDIR/usr/share/icons/hicolor/256x256/apps/"
ln -s lotus-studio.png "$APPDIR/.DirIcon"

TOOL="${APPIMAGETOOL:-$(command -v appimagetool || true)}"
if [ -z "$TOOL" ]; then
  rm -rf -- "$OUT/LotusStudio.AppDir" && mv "$APPDIR" "$OUT/"
  echo "appimagetool not found: left $OUT/LotusStudio.AppDir" >&2
  echo "$OUT/LotusStudio.AppDir"
  exit 0
fi
FILE="$OUT/LotusStudio-$VERSION-linux-$ARCH.AppImage"
ARCH=$ARCH "$TOOL" --no-appstream "$APPDIR" "$FILE" >&2
echo "$FILE"
