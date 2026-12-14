#!/bin/bash
# Builds LotusStudio-<version>-windows-x64-setup.exe, a setup wizard that installs into Program Files (LotusStudio.iss, Inno
# Setup 6), and LotusStudio-<version>-windows-x64.zip, the same folder to unzip anywhere, on Windows (Git Bash, as on
# GitHub's Windows runners) from the built app:
#   mvn -q -pl lotus-studio -am install -DskipTests && lotus-studio/packaging/windows/build-windows.sh target/dist
# Both hold LotusStudio.exe, lotus-agent.cmd and their own Java runtime. ISCC.exe is looked for on
# PATH and in Inno Setup 6's default folders; NO_INSTALLER=1 makes the zip alone.
# Not signed, so SmartScreen asks once: More info > Run anyway.
set -euo pipefail
OUT=${1:-target/dist}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../../.." && pwd)"
VERSION=0.1.7
JAVA_BIN="${JAVA_HOME:+$(cygpath -u "$JAVA_HOME")/bin/}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

IMAGE=$("$HERE/../app-image.sh" "$WORK/image" | tail -1)
cp "$HERE/README-windows.txt" "$IMAGE/"
FILE="$OUT/LotusStudio-$VERSION-windows-x64.zip"
rm -f -- "$FILE"
"${JAVA_BIN}jar" --create --no-manifest --file "$(cygpath -m "$FILE")" -C "$(cygpath -m "$WORK/image")" LotusStudio
echo "$FILE"

[ "${NO_INSTALLER-}" = 1 ] && exit 0
ISCC="$(command -v iscc || command -v ISCC || true)"
for candidate in "/c/Program Files (x86)/Inno Setup 6/ISCC.exe" "/c/Program Files/Inno Setup 6/ISCC.exe"; do
  [ -z "$ISCC" ] && [ -x "$candidate" ] && ISCC="$candidate"
done
if [ -z "$ISCC" ]; then
  echo "build-windows: no ISCC.exe; install Inno Setup 6 (choco install innosetup) or set NO_INSTALLER=1" >&2
  exit 1
fi
# Git Bash would turn /DName=… into a path; Inno Setup's switches must reach it as written
FILE_VERSION=$(echo "$VERSION.0.0.0" | cut -d. -f1-4)
MSYS2_ARG_CONV_EXCL='*' "$ISCC" /Q "/DAppVersion=$VERSION" "/DFileVersion=$FILE_VERSION" "/DSourceDir=$(cygpath -w "$IMAGE")" \
  "/DRepoDir=$(cygpath -w "$REPO")" "/DOutputDir=$(cygpath -w "$OUT")" "$(cygpath -w "$HERE/LotusStudio.iss")"
echo "$OUT/LotusStudio-$VERSION-windows-x64-setup.exe"
