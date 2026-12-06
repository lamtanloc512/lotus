#!/bin/bash
# Makes Lotuspad.app's AOT cache (Contents/Resources/Lotuspad.aot) with ../train-aot.sh: the finished app launched
# once, by its own launcher, with the launcher's options and class path in the launcher's order, on a Mac of the app's
# CPU. The cache holds only for the jars it was made with, so sign-app.sh runs this again once it has changed a jar.
# Elsewhere it removes a cache the app has, which would no longer match, and the app starts without one.
#   lotus-pad/packaging/macos/train-app.sh target/dist/Lotuspad.app <folder to open while training>
set -euo pipefail
APP=${1:?the app}
FOLDER=${2:?the folder to open while training}
HERE="$(cd "$(dirname "$0")" && pwd)"
C="$APP/Contents"
WANT=$(grep -A1 LSArchitecturePriority "$C/Info.plist" | grep -o '<string>[^<]*' | head -1 | sed 's/<string>//')
if [ "$(uname -s)" != Darwin ] || [ "$(uname -m)" != "$WANT" ]; then
  rm -f -- "$C/Resources/Lotuspad.aot"
  echo "train-app: not a Mac of this app's CPU ($WANT), so no AOT cache" >&2
  exit 0
fi
CP=""
for j in $(cd "$C/Resources/lib" && LC_ALL=C ls -- *.jar); do CP="$CP${CP:+:}$C/Resources/lib/$j"; done
# the same collector as the launcher's: a cache made with another one is refused
"$HERE/../train-aot.sh" "$C/Resources/Lotuspad.aot" "$FOLDER" "$C/MacOS/Lotuspad" -XstartOnFirstThread \
  -XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m -XX:ZUncommitDelay=30 --enable-native-access=ALL-UNNAMED -cp "$CP" \
  lotus.pad.Lotuspad || true
