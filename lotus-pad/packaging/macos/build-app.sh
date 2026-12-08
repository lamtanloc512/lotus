#!/bin/bash
# Builds Lotuspad.app for macOS (arm64 or x64) with its own Java 25 runtime, from the built jars.
#   mvn -q install -DskipTests && lotus-pad/packaging/macos/build-app.sh arm64 target/dist
# Runs on macOS or Linux (curl, tar, zip). On a Mac of the same CPU it also launches the app once to make its AOT cache
# (../train-aot.sh), which halves the time to the first window; elsewhere, or with NO_AOT=1, the app has none.
# With SIGN=1 (or SIGN="identity") the app is signed by sign-app.sh after its AOT cache is made, and zipped with ditto,
# which keeps the signatures of its scripts. Unsigned, on first launch run
#   xattr -dr com.apple.quarantine Lotuspad.app
set -euo pipefail
ARCH=${1:?arm64 or x64}
OUT=${2:-target/dist}
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../../.." && pwd)"
SKIJA=0.143.18 VERSION=0.1.6.2
case "$ARCH" in arm64) JARCH=aarch64 ;; x64) JARCH=x64 ;; *) echo "arm64 or x64" >&2; exit 2 ;; esac
WORK="$(mktemp -d)"
trap 'rm -rf -- "$WORK"' EXIT

# the Java 25 runtime (Eclipse Temurin JRE), checked against Adoptium's checksum
API=https://api.adoptium.net/v3
SUM=$(curl -sSf "$API/assets/latest/25/hotspot?architecture=$JARCH&image_type=jre&os=mac&vendor=eclipse" \
  | python3 -c 'import json,sys; print(json.load(sys.stdin)[0]["binary"]["package"]["checksum"])')
curl -sSfL -o "$WORK/jre.tar.gz" "$API/binary/latest/25/ga/mac/$JARCH/jre/hotspot/normal/eclipse"
echo "$SUM  $WORK/jre.tar.gz" | (sha256sum -c - 2>/dev/null || shasum -a 256 -c -) >/dev/null
mkdir "$WORK/jre" && tar xzf "$WORK/jre.tar.gz" -C "$WORK/jre" --strip-components=1
JHOME="$WORK/jre/Contents/Home"

# Skia's macOS library for this architecture
# in the Maven repository MAVEN_OPTS names, if it names one (a self-hosted runner keeps its own), else ~/.m2
REPO_LOCAL=$(printf '%s' "${MAVEN_OPTS:-}" | sed -n 's/.*-Dmaven\.repo\.local=\([^ ]*\).*/\1/p')
M2="${REPO_LOCAL:-$HOME/.m2/repository}/io/github/humbleui"
[ -f "$M2/skija-macos-$ARCH/$SKIJA/skija-macos-$ARCH-$SKIJA.jar" ] || \
  (cd "$REPO" && mvn -q dependency:get -Dartifact="io.github.humbleui:skija-macos-$ARCH:$SKIJA")

APP="$WORK/Lotuspad.app/Contents"
mkdir -p "$APP/MacOS" "$APP/Resources/lib"
# the runtime lives in Contents/ itself and its launcher is Contents/MacOS/Lotuspad, so the process is this
# app's own: macOS names it Lotuspad in the menu bar and the Dock, with this app's icon
cp -R "$JHOME/lib" "$JHOME/conf" "$JHOME/legal" "$JHOME/release" "$APP/"
cp "$JHOME/bin/java" "$APP/MacOS/Lotuspad"
# <java.home>/bin/java for the language servers Lotuspad starts, so they run on a program that is not the app's own
# launcher and macOS does not show them in the Dock as a second Lotuspad
mkdir -p "$APP/bin" && cp "$JHOME/bin/java" "$APP/bin/java"
# Lotuspad and everything it needs at run time (lotus modules, Skia, JWM, AgentScope and its libraries),
# with Skia's library for this Mac in place of the one for the machine that builds
cp "$REPO/lotus-pad/target/lotus-pad-$VERSION-SNAPSHOT.jar" "$APP/Resources/lib/"
(cd "$REPO" && mvn -q -pl lotus-pad dependency:copy-dependencies -DincludeScope=runtime \
  -DoutputDirectory="$APP/Resources/lib")
rm -f -- "$APP/Resources/lib/"skija-linux-*.jar "$APP/Resources/lib/"skija-windows-*.jar "$APP/Resources/lib/"skija-macos-*.jar
cp "$M2/skija-macos-$ARCH/$SKIJA/skija-macos-$ARCH-$SKIJA.jar" "$APP/Resources/lib/"
cp "$HERE/Lotuspad.icns" "$APP/Resources/"
# AccessKit's library for the screen reader bridge (ADR 0073), in the runtime's lib where lotus.desktop looks;
# without Rust the app is built without it and VoiceOver sees an empty window
RUST_TARGET=$([ "$ARCH" = arm64 ] && echo aarch64-apple-darwin || echo x86_64-apple-darwin)
if command -v cargo >/dev/null; then
  ACCESSKIT_WORK="$WORK/accesskit" "$REPO/lotus-desktop/native/build-accesskit.sh" "$APP/lib/libaccesskit.dylib" \
    "$RUST_TARGET"
else
  echo "build-app: no cargo, so no AccessKit library: the app is built without screen reader support" >&2
fi
rm -f -- "$APP/lib/libaccesskit.dylib".*
JARS=$(cd "$APP/Resources/lib" && LC_ALL=C ls -- *.jar | tr '\n' ' ')

cat > "$APP/MacOS/lotuspad-launch" <<'EOF'
#!/bin/bash
# Starts Lotuspad on the bundled Java runtime: the folder open last time (or one given), the system's light
# or dark look, and ~/.lotuspad/syntax-theme.json (or .tmTheme) for syntax colours when present.
CONTENTS="$(cd "$(dirname "$0")/.." && pwd)"
ARGS=()
for a in "$@"; do [[ "$a" == -psn_* ]] || ARGS+=("$a"); done
if [ "$(defaults read -g AppleInterfaceStyle 2>/dev/null)" = "Dark" ]; then ARGS+=("--dark"); fi
if [[ " ${ARGS[*]-} " != *" --syntax "* ]]; then
  for f in "$HOME/.lotuspad/syntax-theme.json" "$HOME/.lotuspad/syntax-theme.tmTheme"; do
    if [ -f "$f" ]; then ARGS+=("--syntax" "$f"); break; fi
  done
fi
if [ ! -t 2 ]; then # started from Finder: keep messages for when something goes wrong
  LOG="$HOME/Library/Logs/Lotuspad.log"
  mkdir -p "$HOME/Library/Logs"
  # over 5 MB: keep it as .1 and the old .1 as .2
  if [ -f "$LOG" ] && [ "$(wc -c <"$LOG")" -gt 5242880 ]; then
    [ -f "$LOG.1" ] && mv -f "$LOG.1" "$LOG.2"
    mv -f "$LOG" "$LOG.1"
  fi
  exec >>"$LOG" 2>&1
fi
# the class path is spelled out in one order, the order the AOT cache was made with
CP=""
for j in @JARS@; do CP="$CP${CP:+:}$CONTENTS/Resources/lib/$j"; done
AOT=()
[ -f "$CONTENTS/Resources/Lotuspad.aot" ] && AOT=("-XX:AOTCache=$CONTENTS/Resources/Lotuspad.aot")
exec "$CONTENTS/MacOS/Lotuspad" -XstartOnFirstThread -XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m -XX:ZUncommitDelay=30 --enable-native-access=ALL-UNNAMED "${AOT[@]+"${AOT[@]}"}" \
  -cp "$CP" lotus.pad.Lotuspad "${ARGS[@]+"${ARGS[@]}"}"
EOF
sed -i.bak "s|@JARS@|$JARS|" "$APP/MacOS/lotuspad-launch" && rm -f -- "$APP/MacOS/lotuspad-launch.bak"
cat > "$APP/MacOS/lotus-agent" <<'EOF'
#!/bin/bash
# The agent from a terminal, on the bundled runtime: lotus-agent [-C folder] [--mode m] [--yes] [--json]
# [--session file] request..., or lotus-agent acp for editors (ACP). Link it into a folder on your PATH:
#   ln -s /Applications/Lotuspad.app/Contents/MacOS/lotus-agent /usr/local/bin/lotus-agent
SELF="$0"
while [ -L "$SELF" ]; do SELF="$(readlink "$SELF")"; done
CONTENTS="$(cd "$(dirname "$SELF")/.." && pwd)"
exec "$CONTENTS/MacOS/Lotuspad" --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true \
  -cp "$CONTENTS/Resources/lib/*" lotus.agent.cli.Cli "$@"
EOF
chmod +x "$APP/MacOS/lotuspad-launch" "$APP/MacOS/Lotuspad" "$APP/MacOS/lotus-agent"

PLIST_ARCH=$([ "$ARCH" = arm64 ] && echo arm64 || echo x86_64)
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
  <key>LSArchitecturePriority</key><array><string>$PLIST_ARCH</string></array>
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
  (cd "$WORK" && mkdir pack && mv Lotuspad.app "README.txt" pack/ && ditto -c -k --sequesterRsrc pack "$ZIP")
else
  (cd "$WORK" && zip -qry "$ZIP" Lotuspad.app "README.txt")
fi
echo "$ZIP"
