#!/bin/bash
# Writes Lotus Studio's AOT cache: launches the packaged app once on a folder, with an empty home, until its first frame,
# and the JVM keeps the classes it loaded and linked, and its profiles, in the cache. A launch that reads the cache
# (-XX:AOTCache) starts in about half the time. The cache holds for the runtime and the jars it was made with, so it
# is made from the finished app, by the app's own launcher, in two runs: one that records what the launch uses
# (-XX:AOTMode=record), then one that writes the cache from it (-XX:AOTMode=create). The one-step -XX:AOTCacheOutput
# would start <java.home>/bin/java for the second, which an app whose launcher is the renamed java has not.
#   train-aot.sh <cache file> <folder to open> <launcher> [launcher arguments…]
# Needs a display: on Linux without one it runs under xvfb-run when that is installed. Exits 0 with the cache
# written, or 1 with nothing written when the launch could not finish within three minutes; the app works either way.
set -uo pipefail
CACHE=${1:?the cache file to write}
FOLDER=${2:?the folder to open}
shift 2
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) native() { cygpath -m "$1"; } ;;
  *) native() { printf '%s' "$1"; } ;;
esac
SCRATCH="$(mktemp -d)"
trap 'rm -rf -- "$SCRATCH"' EXIT
mkdir "$SCRATCH/home"
rm -f -- "$CACHE"
CONFIG="$SCRATCH/lotus-studio.aotconf"
BASE="${JAVA_TOOL_OPTIONS-}"

export JAVA_TOOL_OPTIONS="${BASE:+$BASE }-XX:AOTMode=record -XX:AOTConfiguration=$(native "$CONFIG") \
-Dlotus.startup=exit -Duser.home=$(native "$SCRATCH/home")"
RUN=("$@" "$(native "$FOLDER")" --fresh --light)
if [ "$(uname -s)" = Linux ] && [ -z "${DISPLAY-}${WAYLAND_DISPLAY-}" ] && command -v xvfb-run >/dev/null; then
  RUN=(xvfb-run -a -s "-screen 0 1440x900x24" "${RUN[@]}")
fi
perl -e 'alarm shift; exec @ARGV or die "cannot run $ARGV[0]\n"' 180 "${RUN[@]}" >"$SCRATCH/train.log" 2>&1
if [ -s "$CONFIG" ]; then
  export JAVA_TOOL_OPTIONS="${BASE:+$BASE }-XX:AOTMode=create -XX:AOTConfiguration=$(native "$CONFIG") \
-XX:AOTCache=$(native "$CACHE")"
  perl -e 'alarm shift; exec @ARGV or die "cannot run $ARGV[0]\n"' 300 "$@" >>"$SCRATCH/train.log" 2>&1
fi
if [ -s "$CACHE" ]; then
  echo "AOT cache: $CACHE ($(( $(wc -c <"$CACHE") / 1048576 )) MB)" >&2
  exit 0
fi
rm -f -- "$CACHE"
echo "no AOT cache: the training launch did not finish; the app starts without one. Its output:" >&2
tail -20 "$SCRATCH/train.log" >&2
exit 1
