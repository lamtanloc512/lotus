#!/bin/bash
# Builds Lotuspad-<version>-linux-<arch>.AppImage on Linux (x86_64 or aarch64, the machine's own) from the built app:
#   mvn -q -pl lotus-studio -am install -DskipTests && lotus-studio/packaging/linux/build-appimage.sh target/dist
# Needs appimagetool on the PATH or in $APPIMAGETOOL (https://github.com/AppImage/appimagetool); without it the
# AppDir is left in the output folder, and ./Lotuspad.AppDir/AppRun runs it as the AppImage would.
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
APPDIR="$WORK/Lotuspad.AppDir"
mkdir -p "$APPDIR/usr/lib" "$APPDIR/usr/share/applications" "$APPDIR/usr/share/icons/hicolor/256x256/apps"
rm -f -- "$IMAGE/install.sh"
mv "$IMAGE" "$APPDIR/usr/lib/lotuspad"
cp "$HERE/AppRun" "$APPDIR/AppRun"
cp "$HERE/lotuspad.desktop" "$APPDIR/lotuspad.desktop"
cp "$HERE/lotuspad.desktop" "$APPDIR/usr/share/applications/"
cp "$HERE/lotuspad.png" "$APPDIR/lotuspad.png"
cp "$HERE/lotuspad.png" "$APPDIR/usr/share/icons/hicolor/256x256/apps/"
ln -s lotuspad.png "$APPDIR/.DirIcon"

TOOL="${APPIMAGETOOL:-$(command -v appimagetool || true)}"
if [ -z "$TOOL" ]; then
  rm -rf -- "$OUT/Lotuspad.AppDir" && mv "$APPDIR" "$OUT/"
  echo "appimagetool not found: left $OUT/Lotuspad.AppDir" >&2
  echo "$OUT/Lotuspad.AppDir"
  exit 0
fi
FILE="$OUT/Lotuspad-$VERSION-linux-$ARCH.AppImage"
ARCH=$ARCH "$TOOL" --no-appstream "$APPDIR" "$FILE" >&2
echo "$FILE"
