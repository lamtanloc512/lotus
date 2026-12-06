#!/bin/bash
# Signs Lotuspad.app with a code signing identity, inside out, with the hardened runtime and the JVM's entitlements
# (Lotuspad.entitlements: JIT, Skia's library unpacked at run time).
#   lotus-pad/packaging/macos/sign-app.sh target/dist/Lotuspad.app "Developer ID Application: …"
# Without an identity it takes the first one `security find-identity -p codesigning` lists. A Developer ID identity
# gives an app that can be notarized; an Apple Development one runs on this Mac and on the team's devices.
set -euo pipefail
APP=${1:?the app to sign}
ID=${2:-$(security find-identity -v -p codesigning | awk -F'"' '/"/ {print $2; exit}')}
[ -n "$ID" ] || { echo "sign-app: no code signing identity" >&2; exit 1; }
ENT="$(cd "$(dirname "$0")" && pwd)/Lotuspad.entitlements"
chmod -R u+w "$APP"
xattr -cr "$APP"
MAIN=$(/usr/libexec/PlistBuddy -c "Print :CFBundleExecutable" "$APP/Contents/Info.plist")
# the bundle's own executable is signed with the bundle, last
find "$APP/Contents" -type f ! -path "*/MacOS/Lotuspad" ! -path "*/MacOS/$MAIN" -print0 | while IFS= read -r -d '' f; do
  dir=$(dirname "$f")
  if file -b "$f" | grep -q "Mach-O" || [ "$dir" = "$APP/Contents/MacOS" ] \
      || { [ "$dir" = "$APP/Contents" ] && [ "$(basename "$f")" != Info.plist ]; }; then
    codesign --force --timestamp=none --options runtime --entitlements "$ENT" --sign "$ID" "$f"
  fi
done
codesign --force --timestamp=none --options runtime --entitlements "$ENT" --sign "$ID" "$APP/Contents/MacOS/Lotuspad"
codesign --force --timestamp=none --options runtime --entitlements "$ENT" --sign "$ID" "$APP"
codesign --verify --deep --strict "$APP"
echo "signed $APP with $ID"
