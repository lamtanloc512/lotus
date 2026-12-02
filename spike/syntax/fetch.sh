#!/bin/bash
# SPIKE for task 5.1 (docs/research/syntax.md). Not product code.
# Downloads what both options need into spike/syntax/work/ (ignored by git) and builds tree-sitter's
# native libraries with the system C compiler:
#   spike/syntax/fetch.sh
# Needs curl, tar, unzip, shasum and cc (Xcode's clang on macOS). Every download is checked against the
# SHA-256 below, so a moved tag or a changed jar stops the script.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
WORK="$HERE/work"
mkdir -p "$WORK/lib" "$WORK/native" "$WORK/src" "$WORK/samples" "$WORK/grammars"

get() {
  local url=$1 out=$2 sum=$3
  [ -f "$out" ] || curl -sSfL -o "$out" "$url"
  echo "$sum  $out" | shasum -a 256 -c - >/dev/null || { echo "checksum failed: $url" >&2; rm -f "$out"; exit 1; }
}

C=https://repo1.maven.org/maven2
E=https://download.eclipse.org/tm4e/releases/0.18.0/plugins
G=https://codeload.github.com

# option A, tree-sitter: the Java binding (FFM, MIT) and the C sources of the core and three grammars
get $C/io/github/tree-sitter/jtreesitter/0.27.0/jtreesitter-0.27.0.jar "$WORK/lib/jtreesitter-0.27.0.jar" \
  6fc92a505cd424b66f785f97bc1061846899a0433a39fbbdd99c936b46bfaf9f
get $C/org/jspecify/jspecify/1.0.0/jspecify-1.0.0.jar "$WORK/lib/jspecify-1.0.0.jar" 1fad6e6be7557781e4d33729d49ae1cdc8fdda6fe477bb0cc68ce351eafdfbab
get $G/tree-sitter/tree-sitter/tar.gz/refs/tags/v0.27.2 "$WORK/src/tree-sitter.tgz" 356528363bf7fbad12a2cfeb5a2678c0118ef886a4d69ad9a379db5fdef0735f
get $G/tree-sitter/tree-sitter-java/tar.gz/refs/tags/v0.23.5 "$WORK/src/tree-sitter-java.tgz" cb199e0faae4b2c08425f88cbb51c1a9319612e7b96315a174a624db9bf3d9f0
get $G/tree-sitter/tree-sitter-typescript/tar.gz/refs/tags/v0.23.2 "$WORK/src/tree-sitter-typescript.tgz" 2c4ce711ae8d1218a3b2f899189298159d672870b5b34dff5d937bed2f3e8983
get $G/tree-sitter/tree-sitter-javascript/tar.gz/refs/tags/v0.23.1 "$WORK/src/tree-sitter-javascript.tgz" fc5b8f5a491a6db33ca4854b044b89363ff7615f4291977467f52c1b92a0c032

# option B, TextMate: tm4e's core and its grammar pack (EPL-2.0, Eclipse's p2 site only), and the
# libraries it needs from Maven Central
get $E/org.eclipse.tm4e.core_0.18.0.202608200919.jar "$WORK/lib/tm4e-core-0.18.0.jar" 8ed77bdc34494e18c7a998c4bfa89807c3b73455285bceb563971f828bd777ff
get $E/org.eclipse.tm4e.language_pack_0.18.0.202608200919.jar "$WORK/lib/tm4e-language-pack-0.18.0.jar" 57abbc47f52eb9be5e8149bc77eae5ece2617ee583d337b7109ea30fc587ea31
get $C/org/jruby/joni/joni/2.2.6/joni-2.2.6.jar "$WORK/lib/joni-2.2.6.jar" fb33f60ab43e38653317bbf41a1fec89cbee270c48e53b0b56d1165c00de0e07
get $C/org/jruby/jcodings/jcodings/1.0.63/jcodings-1.0.63.jar "$WORK/lib/jcodings-1.0.63.jar" ef11e1741a65160c5619cd2c3c79c40ee0affda847062f012616034b9d10e719
get $C/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar "$WORK/lib/gson-2.13.2.jar" dd0ce1b55a3ed2080cb70f9c655850cda86c206862310009dcb5e5c95265a5e0
get $C/org/snakeyaml/snakeyaml-engine/2.10/snakeyaml-engine-2.10.jar "$WORK/lib/snakeyaml-engine-2.10.jar" c99d9fd66c7c251d881a9cd95089b7c8044c29a1b02983d7036981bd4354ec37

get https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/java.base/share/classes/java/util/HashMap.java \
  "$WORK/samples/HashMap.java" f3f1d144fdd482730280697ebd94971cfff0480e6016dd5c7e46c47f4b9e3d44
get https://raw.githubusercontent.com/colinhacks/zod/v3.23.8/src/types.ts "$WORK/samples/types.ts" e98b4b517c2552aea380980d5669ea9a88dc40cb2a163a3bb188575aa4ddecc8

for t in tree-sitter tree-sitter-java tree-sitter-typescript tree-sitter-javascript; do
  rm -rf "${WORK:?}/src/$t" && mkdir "$WORK/src/$t" && tar xzf "$WORK/src/$t.tgz" -C "$WORK/src/$t" --strip-components=1
done

case "$(uname -s)" in Darwin) EXT=dylib ;; *) EXT=so ;; esac
CFLAGS=(-O2 -fPIC -shared)
S="$WORK/src"
cc "${CFLAGS[@]}" -std=c11 -I"$S/tree-sitter/lib/include" -I"$S/tree-sitter/lib/src" \
  "$S/tree-sitter/lib/src/lib.c" -o "$WORK/native/libtree-sitter.$EXT"
cc "${CFLAGS[@]}" -I"$S/tree-sitter-java/src" "$S/tree-sitter-java/src/parser.c" \
  -o "$WORK/native/libtree-sitter-java.$EXT"
cc "${CFLAGS[@]}" -I"$S/tree-sitter-typescript/typescript/src" "$S/tree-sitter-typescript/typescript/src/parser.c" \
  "$S/tree-sitter-typescript/typescript/src/scanner.c" -o "$WORK/native/libtree-sitter-typescript.$EXT"

# TypeScript's query extends JavaScript's. JavaScript's goes first so that TypeScript's patterns win under
# the spike's rule (a later pattern over an earlier one for the same node).
cp "$S/tree-sitter-java/queries/highlights.scm" "$WORK/grammars/java.scm"
cat "$S/tree-sitter-javascript/queries/highlights.scm" "$S/tree-sitter-typescript/queries/highlights.scm" \
  > "$WORK/grammars/typescript.scm"

unzip -o -q -j "$WORK/lib/tm4e-language-pack-0.18.0.jar" 'syntaxes/java/java.tmLanguage.json' -d "$WORK/grammars"
unzip -o -q -j "$WORK/lib/tm4e-language-pack-0.18.0.jar" 'syntaxes/typescript/typescript.tmLanguage.json' \
  -d "$WORK/grammars"

ls -l "$WORK/native" "$WORK/grammars"
