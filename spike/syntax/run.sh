#!/bin/bash
# SPIKE for task 5.1 (docs/research/syntax.md). Not product code.
# Compiles the spike against the product's classes and measures each engine on each file, one fresh JVM per
# run, three runs each. Run from the repository root after fetch.sh and a compile of lotus-pad:
#   mvn -q -pl lotus-pad -am compile && spike/syntax/fetch.sh && spike/syntax/run.sh
# Arguments go to one run instead, for example: spike/syntax/run.sh ts java spike/syntax/work/samples/HashMap.java dump 0 40
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="$ROOT/spike/syntax/work"
CP="$WORK/classes"
for m in lotus-motion lotus-api lotus-core lotus-kit lotus-pad; do CP="$CP:$ROOT/$m/target/classes"; done
for j in "$WORK"/lib/*.jar; do CP="$CP:$j"; done
mkdir -p "$WORK/classes/META-INF" && cp -R "$ROOT/spike/syntax/src/META-INF/services" "$WORK/classes/META-INF/"
javac -q -d "$WORK/classes" -cp "$CP" "$ROOT"/spike/syntax/src/spike/syntax/*.java 2>/dev/null \
  || javac -d "$WORK/classes" -cp "$CP" "$ROOT"/spike/syntax/src/spike/syntax/*.java
JAVA=(java --enable-native-access=ALL-UNNAMED -Xmx2g -Dspike.work="$WORK" -cp "$CP" spike.syntax.Bench)
if [ $# -gt 0 ]; then exec "${JAVA[@]}" "$@"; fi
java -version 2>&1 | head -1
sysctl -n machdep.cpu.brand_string 2>/dev/null || uname -m
for run in 1 2 3; do
  for f in "java $WORK/samples/HashMap.java" "typescript $WORK/samples/types.ts"; do
    for e in lexer ts tm; do
      set -- $f
      /usr/bin/time -l "${JAVA[@]}" "$e" "$1" "$2" 2>"$WORK/time.txt"
      echo "  maxRSS=$(awk '/maximum resident/ {printf "%.0fMB", $1/1048576}' "$WORK/time.txt")"
    done
  done
done
