#!/bin/bash
# Makes LotusStudio.app's AOT cache (Contents/Resources/LotusStudio.aot) with ../train-aot.sh: the finished app
# launched once, by its own launcher with the launcher's options, on a Mac of the app's CPU. The cache holds only for
# the jars it was made with, so sign-app.sh runs this again once it has changed a jar. Elsewhere it removes a cache the
# app has, which would no longer match, and the app starts without one.
#   lotus-studio/packaging/macos/train-app.sh target/dist/LotusStudio.app <folder to open while training>
set -euo pipefail
APP=${1:?the app}
FOLDER=${2:?the folder to open while training}
HERE="$(cd "$(dirname "$0")" && pwd)"
C="$APP/Contents"
WANT=$(grep -A1 LSArchitecturePriority "$C/Info.plist" | grep -o '<string>[^<]*' | head -1 | sed 's/<string>//')
if [ "$(uname -s)" != Darwin ] || [ "$(uname -m)" != "$WANT" ]; then
  rm -f -- "$C/Resources/LotusStudio.aot"
  echo "train-app: not a Mac of this app's CPU ($WANT), so no AOT cache" >&2
  exit 0
fi
# the same collector and options as the launcher's: a cache made with others is refused
"$HERE/../train-aot.sh" "$C/Resources/LotusStudio.aot" "$FOLDER" "$C/MacOS/LotusStudio" -XstartOnFirstThread \
  -XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m -XX:ZUncommitDelay=30 --enable-native-access=ALL-UNNAMED \
  --add-opens=java.base/java.lang=ALL-UNNAMED -jar "$C/Resources/app/quarkus-run.jar" || true
