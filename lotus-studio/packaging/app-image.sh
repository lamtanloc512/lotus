#!/usr/bin/env bash
# Builds Lotus Studio as a jpackage app image for the machine it runs on (Linux, or Windows under Git Bash): its own
# Java 25 runtime, the launcher LotusStudio, the Quarkus app it starts, and lotus-agent, the agent from a terminal.
# Linux's AppImage and the Windows installer and zip are made from it; macOS has its own script (macos/build-app.sh).
# jpackage builds only for its own OS and CPU, and the Quarkus app names the jars it was built with (Skia's for this
# machine among them), so each release builds on its own runner. The launcher reads an AOT cache made by one launch of
# the finished image (train-aot.sh); without a display the image is made without it. NO_AOT=1 skips it.
#   mvn -q -pl lotus-studio -am install -DskipTests && lotus-studio/packaging/app-image.sh <dest>
# Prints the app image's folder.
set -euo pipefail
DEST=${1:?the folder to make the app image in}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
VERSION=0.1.7
JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}"
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) OS=windows; native() { cygpath -m "$1"; } ;;
  Darwin) echo "use macos/build-app.sh on macOS" >&2; exit 2 ;;
  *) OS=linux; native() { printf '%s' "$1"; } ;;
esac
# Git Bash runs a Windows path like C:\jdk\bin only once it is written the Unix way
[ "$OS" = windows ] && [ -n "${JAVA_HOME-}" ] && JAVA_BIN="$(cygpath -u "$JAVA_HOME")/bin/"
APP="$REPO/lotus-studio/target/quarkus-app"
[ -f "$APP/quarkus-run.jar" ] || { echo "build lotus-studio first: $APP is missing" >&2; exit 2; }

ICON="$HERE/linux/lotus-studio.png"
[ "$OS" = windows ] && ICON="$HERE/windows/LotusStudio.ico"
mkdir -p "$DEST"
rm -rf -- "${DEST:?}/LotusStudio"
# the runtime is jpackage's default set of modules and keeps bin/java: lotus-agent and the managed language servers
# (JDT LS, Metals) run on the Java Lotus Studio runs on
"${JAVA_BIN}jpackage" --type app-image --name LotusStudio --app-version "$VERSION" \
  --vendor "The Lotus contributors" --copyright "Apache-2.0" \
  --description "A code editor and coding-agent harness" \
  --input "$(native "$APP")" --main-jar quarkus-run.jar \
  --java-options --enable-native-access=ALL-UNNAMED \
  --java-options --add-opens=java.base/java.lang=ALL-UNNAMED \
  --java-options -XX:+UseZGC --java-options -Xmx4g --java-options -XX:SoftMaxHeapSize=768m \
  --java-options -XX:ZUncommitDelay=30 \
  --jlink-options "--strip-debug --no-man-pages --no-header-files --generate-cds-archive" \
  --icon "$(native "$ICON")" --dest "$(native "$DEST")"
IMAGE="$DEST/LotusStudio"
cp "$REPO/LICENSE" "$REPO/NOTICE" "$IMAGE/"

if [ "$OS" = windows ]; then
  RUNTIME="$IMAGE/runtime" APPDIR="$IMAGE/app" LAUNCHER="$IMAGE/LotusStudio.exe" ACCESSKIT=accesskit.dll
else
  RUNTIME="$IMAGE/lib/runtime" APPDIR="$IMAGE/lib/app" LAUNCHER="$IMAGE/bin/LotusStudio" ACCESSKIT=libaccesskit.so
fi

# lotus-agent [-C folder] [--mode m] [--yes] [--json] [--session file] request…, or lotus-agent acp for editors (ACP):
# the agent's jars of the Quarkus app on the bundled runtime, no window
if [ "$OS" = windows ]; then
  cat > "$IMAGE/lotus-agent.cmd" <<'CMD'
@echo off
"%~dp0runtime\bin\java.exe" --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true -cp "%~dp0app\lib\main\*" lotus.agent.cli.Cli %*
CMD
else
  cat > "$IMAGE/bin/lotus-agent" <<'AGENT'
#!/usr/bin/env bash
SELF="$(readlink -f "$0")"
IMAGE="$(cd "$(dirname "$SELF")/.." && pwd)"
exec "$IMAGE/lib/runtime/bin/java" --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true \
  -cp "$IMAGE/lib/app/lib/main/*" lotus.agent.cli.Cli "$@"
AGENT
  chmod +x "$IMAGE/bin/lotus-agent"
fi

# AccessKit's library for the screen reader bridge (ADR 0073), in the runtime's lib where lotus.desktop looks: one
# built before (LOTUS_ACCESSKIT), else built now with Rust; without either the image has no screen reader support
if [ -n "${LOTUS_ACCESSKIT-}" ] && [ -f "$LOTUS_ACCESSKIT" ]; then
  cp "$LOTUS_ACCESSKIT" "$RUNTIME/lib/$ACCESSKIT"
elif command -v cargo >/dev/null; then
  WORK="$(mktemp -d)"
  ACCESSKIT_WORK="$WORK" "$REPO/lotus-desktop/native/build-accesskit.sh" "$RUNTIME/lib/$ACCESSKIT"
  rm -rf -- "$WORK" "$RUNTIME/lib/$ACCESSKIT".*
else
  echo "app-image: no cargo and no LOTUS_ACCESSKIT, so no AccessKit library: no screen reader support" >&2
fi

if [ "$OS" = linux ]; then
  cp "$HERE/linux/lotus-studio.png" "$IMAGE/lotus-studio.png"
  cp "$HERE/linux/lotus-studio.desktop" "$IMAGE/lotus-studio.desktop"
  cp "$HERE/linux/install.sh" "$IMAGE/install.sh"
  chmod +x "$IMAGE/install.sh"
fi

if [ "${NO_AOT-}" != 1 ] && "$HERE/train-aot.sh" "$APPDIR/LotusStudio.aot" "$REPO" "$LAUNCHER"; then
  printf 'java-options=-XX:AOTCache=$APPDIR/LotusStudio.aot\n' >>"$APPDIR/LotusStudio.cfg"
fi
echo "$IMAGE"
