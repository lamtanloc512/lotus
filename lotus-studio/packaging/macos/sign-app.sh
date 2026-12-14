#!/bin/bash
# Signs LotusStudio.app with a code signing identity, inside out, with the hardened runtime and the JVM's entitlements
# (LotusStudio.entitlements: JIT, Skia's library unpacked at run time).
#   lotus-studio/packaging/macos/sign-app.sh target/dist/LotusStudio.app "Developer ID Application: …"
# Without an identity it takes the first one `security find-identity -p codesigning` lists. A Developer ID identity
# gives an app that can be notarized; an Apple Development one runs on this Mac and on the team's devices.
# The native libraries inside the jars (Skia's, JWM's, Netty's) are signed too and put back, as notarization asks of
# every binary in the bundle; a jar's own signature files are dropped, since the jar changes. A Developer ID
# signature carries Apple's secure timestamp, which notarization needs; any other is made without one, offline.
# A changed jar no longer matches the app's AOT cache, so the cache is made again (train-app.sh, opening
# TRAIN_FOLDER, the current folder by default) before the bundle is signed.
set -euo pipefail
APP=${1:?the app to sign}
APP="$(cd "$APP" && pwd)"
ID=${2:-$(security find-identity -v -p codesigning | awk -F'"' '/"/ {print $2; exit}')}
[ -n "$ID" ] || { echo "sign-app: no code signing identity" >&2; exit 1; }
ENT="$(cd "$(dirname "$0")" && pwd)/LotusStudio.entitlements"
case "$ID" in "Developer ID"*) TS=--timestamp ;; *) TS=--timestamp=none ;; esac
chmod -R u+w "$APP"
xattr -cr "$APP"
HERE="$(cd "$(dirname "$0")" && pwd)"
NATIVE="$(mktemp -d)"
CHANGED="$(mktemp)"
trap 'rm -rf -- "$NATIVE" "$CHANGED"' EXIT
find "$APP/Contents" -name "*.jar" -print0 | while IFS= read -r -d '' jar; do
  libs=$(unzip -Z1 "$jar" | grep -E '\.(dylib|jnilib)$' || true)
  [ -n "$libs" ] || continue
  rm -rf -- "${NATIVE:?}"/* && (cd "$NATIVE" && unzip -qo "$jar" $libs)
  for lib in $libs; do
    codesign --force "$TS" --options runtime --sign "$ID" "$NATIVE/$lib"
  done
  zip -qd "$jar" 'META-INF/*.SF' 'META-INF/*.RSA' 'META-INF/*.DSA' 'META-INF/*.EC' >/dev/null 2>&1 || true
  (cd "$NATIVE" && zip -q "$jar" $libs)
  echo "signed the native libraries in $(basename "$jar")"
  echo "$jar" >> "$CHANGED"
done
if [ -s "$CHANGED" ] && [ -f "$APP/Contents/Resources/LotusStudio.aot" ]; then
  "$HERE/train-app.sh" "$APP" "${TRAIN_FOLDER:-$PWD}"
fi
MAIN=$(/usr/libexec/PlistBuddy -c "Print :CFBundleExecutable" "$APP/Contents/Info.plist")
# the bundle's own executable is signed with the bundle, last
find "$APP/Contents" -type f ! -path "*/MacOS/LotusStudio" ! -path "*/MacOS/$MAIN" -print0 | while IFS= read -r -d '' f; do
  dir=$(dirname "$f")
  if file -b "$f" | grep -q "Mach-O" || [ "$dir" = "$APP/Contents/MacOS" ] \
      || { [ "$dir" = "$APP/Contents" ] && [ "$(basename "$f")" != Info.plist ]; }; then
    codesign --force "$TS" --options runtime --entitlements "$ENT" --sign "$ID" "$f"
  fi
done
codesign --force "$TS" --options runtime --entitlements "$ENT" --sign "$ID" "$APP/Contents/MacOS/LotusStudio"
codesign --force "$TS" --options runtime --entitlements "$ENT" --sign "$ID" "$APP"
codesign --verify --deep --strict "$APP"
echo "signed $APP with $ID"
