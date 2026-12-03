#!/bin/bash
# Builds Lotuspad-<version>-windows-x64.zip on Windows (Git Bash, as on GitHub's Windows runners) from the built jars:
#   mvn -q install -DskipTests && lotus-pad/packaging/windows/build-windows.sh target/dist
# The zip holds the Lotuspad folder: Lotuspad.exe, lotus-agent.exe (a console program) and their own Java runtime.
# Not signed, so SmartScreen asks once: More info > Run anyway.
set -euo pipefail
OUT=${1:-target/dist}
HERE="$(cd "$(dirname "$0")" && pwd)"
VERSION=0.1.0
JAVA_BIN="${JAVA_HOME:+$(cygpath -u "$JAVA_HOME")/bin/}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

IMAGE=$("$HERE/../app-image.sh" "$WORK/image" | tail -1)
cp "$HERE/README-windows.txt" "$IMAGE/"
FILE="$OUT/Lotuspad-$VERSION-windows-x64.zip"
rm -f -- "$FILE"
"${JAVA_BIN}jar" --create --no-manifest --file "$(cygpath -m "$FILE")" -C "$(cygpath -m "$WORK/image")" Lotuspad
echo "$FILE"
