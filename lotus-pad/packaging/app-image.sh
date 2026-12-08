#!/bin/bash
# Builds Lotuspad as a jpackage app image (its own trimmed Java 25 runtime, launchers Lotuspad and lotus-agent) for the
# machine it runs on, from the built jars. Linux's AppImage and the Windows zip are made from it; macOS has its own
# script (macos/build-app.sh). jpackage builds only for its own OS and CPU, so each release runs on its own runner.
# Lotuspad's launcher reads an AOT cache made by one launch of the finished image (train-aot.sh); without a display
# the image is made without it. NO_AOT=1 skips it.
#   mvn -q install -DskipTests && lotus-pad/packaging/app-image.sh target/image
# Prints the app image's folder.
set -euo pipefail
DEST=${1:?the folder to make the app image in}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
VERSION=0.1.6.4
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) OS=windows; native() { cygpath -m "$1"; } ;;
  Darwin) echo "use macos/build-app.sh on macOS" >&2; exit 2 ;;
  *) OS=linux; native() { printf '%s' "$1"; } ;;
esac
# Git Bash runs a Windows path like C:\jdk\bin only once it is written the Unix way
[ "$OS" = windows ] && [ -n "${JAVA_HOME-}" ] && JAVA_BIN="$(cygpath -u "$JAVA_HOME")/bin/"
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

# Lotuspad and everything it needs at run time; the build machine's profile picked its own Skia library
mkdir "$WORK/input"
cp "$REPO/lotus-pad/target/lotus-pad-$VERSION-SNAPSHOT.jar" "$WORK/input/"
(cd "$REPO" && mvn -q -pl lotus-pad dependency:copy-dependencies -DincludeScope=runtime \
  -DoutputDirectory="$(native "$WORK/input")")

# the agent from a terminal: lotus-agent [-C folder] [--mode m] [--yes] [--json] [--session file] request…, or
# lotus-agent acp for editors (ACP); a console program on Windows
cat > "$WORK/lotus-agent.properties" <<PROPS
main-class=lotus.agent.cli.Cli
java-options=--enable-native-access=ALL-UNNAMED -Djava.awt.headless=true
win-console=true
PROPS

ICON="$HERE/linux/lotuspad.png"
[ "$OS" = windows ] && ICON="$HERE/windows/Lotuspad.ico"
mkdir -p "$DEST"
rm -rf -- "${DEST:?}/Lotuspad"
# the runtime is jpackage's default set of modules and keeps bin/java: managed language servers (JDT LS, Metals) run
# on the Java Lotuspad runs on
"${JAVA_BIN}jpackage" --type app-image --name Lotuspad --app-version "$VERSION" \
  --vendor "The Lotus contributors" --copyright "Apache-2.0" \
  --description "A coding-agent harness and code editor" \
  --input "$(native "$WORK/input")" --main-jar "lotus-pad-$VERSION-SNAPSHOT.jar" --main-class lotus.pad.Lotuspad \
  --java-options --enable-native-access=ALL-UNNAMED --java-options -XX:+UseZGC --java-options -Xmx4g --java-options -XX:SoftMaxHeapSize=768m \
  --java-options -XX:ZUncommitDelay=30 \
  --add-launcher "lotus-agent=$(native "$WORK/lotus-agent.properties")" \
  --jlink-options "--strip-debug --no-man-pages --no-header-files --generate-cds-archive" \
  --icon "$(native "$ICON")" --dest "$(native "$DEST")"
cp "$REPO/LICENSE" "$REPO/NOTICE" "$DEST/Lotuspad/"

# AccessKit's library for the screen reader bridge (ADR 0073), in the runtime's lib where lotus.desktop looks;
# without Rust the image is made without it and Narrator or Orca sees an empty window
if [ "$OS" = windows ]; then RUNTIME="$DEST/Lotuspad/runtime" ACCESSKIT=accesskit.dll
else RUNTIME="$DEST/Lotuspad/lib/runtime" ACCESSKIT=libaccesskit.so; fi
if command -v cargo >/dev/null; then
  ACCESSKIT_WORK="$WORK/accesskit" "$REPO/lotus-desktop/native/build-accesskit.sh" "$RUNTIME/lib/$ACCESSKIT"
  rm -f -- "$RUNTIME/lib/$ACCESSKIT".*
else
  echo "app-image: no cargo, so no AccessKit library: the image is made without screen reader support" >&2
fi

if [ "$OS" = windows ]; then APPDIR="$DEST/Lotuspad/app" LAUNCHER="$DEST/Lotuspad/Lotuspad.exe"
else APPDIR="$DEST/Lotuspad/lib/app" LAUNCHER="$DEST/Lotuspad/bin/Lotuspad"; fi
if [ "${NO_AOT-}" != 1 ] && "$HERE/train-aot.sh" "$APPDIR/Lotuspad.aot" "$REPO" "$LAUNCHER"; then
  printf 'java-options=-XX:AOTCache=$APPDIR/Lotuspad.aot\n' >>"$APPDIR/Lotuspad.cfg"
fi
echo "$DEST/Lotuspad"
