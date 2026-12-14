#!/bin/bash
# Builds Lotuspad.app for macOS (arm64 or x64) with its own Java 25 runtime, from the built Quarkus app:
#   mvn -q -pl lotus-studio -am install -DskipTests && lotus-studio/packaging/macos/build-app.sh arm64 target/dist
# Runs on a Mac of that CPU only: the Quarkus app names the jars it was built with, Skia's library for the building
# machine among them, so it cannot take another machine's. It launches the app once to make its AOT cache
# (train-app.sh, ../train-aot.sh), which halves the time to the first window; NO_AOT=1 skips it.
# With SIGN=1 (or SIGN="identity") the app is signed by sign-app.sh after its AOT cache is made, and zipped with ditto,
# which keeps the signatures of its scripts. Unsigned, on first launch run
#   xattr -dr com.apple.quarantine Lotuspad.app
set -euo pipefail
ARCH=${1:?arm64 or x64}
OUT=${2:-target/dist}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../../.." && pwd)"
VERSION=0.1.7
case "$ARCH" in arm64) JARCH=aarch64 MARCH=arm64 ;; x64) JARCH=x64 MARCH=x86_64 ;; *) echo "arm64 or x64" >&2; exit 2 ;; esac
if [ "$(uname -s)" != Darwin ] || [ "$(uname -m)" != "$MARCH" ]; then
  echo "build-app: build Lotuspad.app for $ARCH on a Mac of that CPU" >&2
  exit 2
fi
QUARKUS="$REPO/lotus-studio/target/quarkus-app"
[ -f "$QUARKUS/quarkus-run.jar" ] || { echo "build lotus-studio first: $QUARKUS is missing" >&2; exit 2; }
ls "$QUARKUS/lib/main/" | grep -q "skija-macos-$ARCH" \
  || { echo "build-app: the Quarkus app was not built with Skia for macos-$ARCH" >&2; exit 2; }
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

# the Java 25 runtime (Eclipse Temurin JRE), checked against Adoptium's checksum
API=https://api.adoptium.net/v3
SUM=$(curl -sSf "$API/assets/latest/25/hotspot?architecture=$JARCH&image_type=jre&os=mac&vendor=eclipse" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["binary"]["package"]["checksum"])')
curl -sSfL -o "$WORK/jre.tar.gz" "$API/binary/latest/25/ga/mac/$JARCH/jre/hotspot/normal/eclipse"
echo "$SUM  $WORK/jre.tar.gz" | shasum -a 256 -c - >/dev/null
mkdir "$WORK/jre" && tar xzf "$WORK/jre.tar.gz" -C "$WORK/jre" --strip-components=1
JHOME="$WORK/jre/Contents/Home"

APP="$WORK/Lotuspad.app/Contents"
mkdir -p "$APP/MacOS" "$APP/Resources"
# the runtime lives in Contents/ itself and its launcher is Contents/MacOS/Lotuspad, so the process is this
# app's own: macOS names it Lotuspad in the menu bar and the Dock, with this app's icon
cp -R "$JHOME/lib" "$JHOME/conf" "$JHOME/legal" "$JHOME/release" "$APP/"
cp "$JHOME/bin/java" "$APP/MacOS/Lotuspad"
# <java.home>/bin/java for lotus-agent and the language servers, so they run on a program that is not the app's own
# launcher and macOS does not show them in the Dock as a second Lotuspad
mkdir -p "$APP/bin" && cp "$JHOME/bin/java" "$APP/bin/java"
cp -R "$QUARKUS" "$APP/Resources/app"
cp "$HERE/Lotuspad.icns" "$APP/Resources/"
cp "$REPO/LICENSE" "$REPO/NOTICE" "$APP/Resources/"
# AccessKit's library for the screen reader bridge (ADR 0073), in the runtime's lib where lotus.desktop looks
if [ -n "${LOTUS_ACCESSKIT-}" ] && [ -f "$LOTUS_ACCESSKIT" ]; then
  cp "$LOTUS_ACCESSKIT" "$APP/lib/libaccesskit.dylib"
elif command -v cargo >/dev/null; then
  RUST_TARGET=$([ "$ARCH" = arm64 ] && echo aarch64-apple-darwin || echo x86_64-apple-darwin)
  ACCESSKIT_WORK="$WORK/accesskit" "$REPO/lotus-desktop/native/build-accesskit.sh" "$APP/lib/libaccesskit.dylib" \
    "$RUST_TARGET"
  rm -f -- "$APP/lib/libaccesskit.dylib".*
else
  echo "build-app: no cargo and no LOTUS_ACCESSKIT, so no AccessKit library: VoiceOver sees an empty window" >&2
fi

cat > "$APP/MacOS/lotuspad-launch" <<'EOF'
#!/bin/bash
# Starts Lotuspad on the bundled Java runtime: lotuspad-launch [folder | file] [--dark | --light].
CONTENTS="$(cd "$(dirname "$0")/.." && pwd)"
ARGS=()
for a in "$@"; do [[ "$a" == -psn_* ]] || ARGS+=("$a"); done
if [[ " ${ARGS[*]-} " != *" --light "* ]] && [ "$(defaults read -g AppleInterfaceStyle 2>/dev/null)" = "Dark" ]; then
  ARGS+=("--dark")
fi
if [ ! -t 2 ]; then # started from Finder: keep what the JVM says before Lotuspad's own log starts
  LOG="$HOME/Library/Logs/Lotuspad.log"
  mkdir -p "$HOME/Library/Logs"
  if [ -f "$LOG" ] && [ "$(wc -c <"$LOG")" -gt 5242880 ]; then mv -f "$LOG" "$LOG.1"; fi
  exec >>"$LOG" 2>&1
fi
AOT=()
[ -f "$CONTENTS/Resources/Lotuspad.aot" ] && AOT=("-XX:AOTCache=$CONTENTS/Resources/Lotuspad.aot")
exec "$CONTENTS/MacOS/Lotuspad" -XstartOnFirstThread -XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m \
  -XX:ZUncommitDelay=30 --enable-native-access=ALL-UNNAMED --add-opens=java.base/java.lang=ALL-UNNAMED \
  "${AOT[@]+"${AOT[@]}"}" -jar "$CONTENTS/Resources/app/quarkus-run.jar" "${ARGS[@]+"${ARGS[@]}"}"
EOF
cat > "$APP/MacOS/lotus-agent" <<'EOF'
#!/bin/bash
# The agent from a terminal, on the bundled runtime: lotus-agent [-C folder] [--mode m] [--yes] [--json]
# [--session file] request..., or lotus-agent acp for editors (ACP). Link it into a folder on your PATH:
#   ln -s /Applications/Lotuspad.app/Contents/MacOS/lotus-agent /usr/local/bin/lotus-agent
SELF="$0"
while [ -L "$SELF" ]; do SELF="$(readlink "$SELF")"; done
CONTENTS="$(cd "$(dirname "$SELF")/.." && pwd)"
exec "$CONTENTS/bin/java" --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true \
  -cp "$CONTENTS/Resources/app/lib/main/*" lotus.agent.cli.Cli "$@"
EOF
chmod +x "$APP/MacOS/lotuspad-launch" "$APP/MacOS/Lotuspad" "$APP/MacOS/lotus-agent" "$APP/bin/java"

cat > "$APP/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleName</key><string>Lotuspad</string>
  <key>CFBundleDisplayName</key><string>Lotuspad</string>
  <key>CFBundleIdentifier</key><string>dev.lotusui.lotuspad</string>
  <key>CFBundleVersion</key><string>$VERSION</string>
  <key>CFBundleShortVersionString</key><string>$VERSION</string>
  <key>CFBundleExecutable</key><string>lotuspad-launch</string>
  <key>CFBundleIconFile</key><string>Lotuspad</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>LSMinimumSystemVersion</key><string>12.0</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.developer-tools</string>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSSupportsAutomaticGraphicsSwitching</key><true/>
  <key>LSArchitecturePriority</key><array><string>$MARCH</string></array>
</dict>
</plist>
EOF

# the app is whole (its Info.plist written) before it is launched to train: AppKit hangs a bundle without one
if [ "${NO_AOT-}" != 1 ]; then
  "$HERE/train-app.sh" "$WORK/Lotuspad.app" "$REPO"
fi

cp "$HERE/README-mac.txt" "$WORK/README.txt"
mkdir -p "$OUT"
ZIP="$(cd "$OUT" && pwd)/Lotuspad-$VERSION-macos-$ARCH.zip"
rm -f -- "$ZIP"
if [ -n "${SIGN-}" ]; then
  WHO=(); [ "$SIGN" = 1 ] || WHO=("$SIGN")
  "$HERE/sign-app.sh" "$WORK/Lotuspad.app" "${WHO[@]+"${WHO[@]}"}"
  (cd "$WORK" && mkdir pack && mv Lotuspad.app README.txt pack/ && ditto -c -k --sequesterRsrc pack "$ZIP")
else
  (cd "$WORK" && zip -qry "$ZIP" Lotuspad.app README.txt)
fi
echo "$ZIP"
