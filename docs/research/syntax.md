# How Lotuspad parses code for syntax colours

> Vietnamese reader copy: [syntax.vi.md](syntax.vi.md).

Task 5.1 of the Lotuspad plan (epic E5). It compares tree-sitter, called through the Foreign Function and
Memory API, with TextMate grammars run in pure Java. December 2026, against `main` at `f0e509b`. The spike
that produced the numbers is in [`spike/syntax`](../../spike/syntax). It is throwaway code. It is not in
the Maven build and changes nothing in Lotuspad.

## What the code does today

`lotus.pad.Languages` has five hand-written lexers (`c`, `hash`, `json`, `md`, `xml`) and keyword tables
for ten languages. Each lexer is a `lotus.api.Highlighter`. It takes one line and an `int` state (inside a
block comment, inside a text block) and returns styled tokens and the next state. Tokens are named with
TextMate scopes (`keyword.control`, `string.quoted`) and coloured by `lotus.kit.SyntaxTheme`.
`lotus.core.Highlights.rows` remembers the state at the start of each line per editor. Each frame, it
finds the first changed character with `Arrays.mismatch` and runs the lexer from that line down to the
last visible one.

This design is fast. It cannot be exact, and it has no tree. There is no outline, no selection by syntax
node, and no embedded language (a code block in Markdown, JSX).

## The decision in five lines

1. Lotuspad parses code with tree-sitter, through `jtreesitter` (the official Java binding, built on FFM,
   MIT), in a new module `lotus-syntax`.
2. The core library and each grammar are compiled from pinned sources for every platform by a script in
   CI, shipped beside the app, and loaded by absolute path.
3. Highlight queries name captures in the usual tree-sitter vocabulary. One table maps them to TextMate
   scopes, so `SyntaxTheme` and imported themes keep working unchanged.
4. Trees stay in one object of the shell that owns them. The view only sees immutable `Colours`, which
   follow each edit and are patched when a parse finishes.
5. The hand-written lexers stay as the fallback for languages without a grammar. TextMate (Eclipse tm4e)
   is rejected. Here it was 4 to 30 times slower per keystroke and per whole file, it gives no tree, and
   it is not on Maven Central.

## What was measured

Both options and today's lexer ran on the same two files, one fresh JVM per run, three runs each. The
numbers are the median of the three runs.

- Java is [`HashMap.java`](https://raw.githubusercontent.com/openjdk/jdk/jdk-25%2B36/src/java.base/share/classes/java/util/HashMap.java)
  from JDK 25, 2,589 lines and 99 KB.
- TypeScript is [`types.ts`](https://raw.githubusercontent.com/colinhacks/zod/v3.23.8/src/types.ts) from zod
  3.23.8, 5,302 lines and 154 KB.
- tree-sitter is core 0.27.2 with jtreesitter 0.27.0, tree-sitter-java 0.23.5, tree-sitter-typescript
  0.23.2, and the highlight queries those repositories ship. TypeScript's query extends
  tree-sitter-javascript 0.23.1's. The spike puts JavaScript's first, so TypeScript's patterns win under
  the spike's precedence rule (below). `tree-sitter.json` lists them the other way round.
- TextMate is tm4e 0.18.0 with joni 2.2.6 and the `java` and `typescript` grammars from tm4e's language
  pack (VS Code's grammars).
- The machine was an Apple M4 Pro with Corretto 25.0.5.1. Other agents were building at the same time,
  with a load average of 11 to 16, so treat differences under 1.5x as noise. Two earlier full runs gave
  the same ranking.

The commands, from the worktree's root:

```bash
mvn -q -pl lotus-pad -am compile
spike/syntax/fetch.sh
spike/syntax/run.sh > spike/syntax/results.txt 2>&1
spike/syntax/median.py < spike/syntax/results.txt
```

The raw output of the run summarised here is [`spike/syntax/results.txt`](../../spike/syntax/results.txt).
Times are milliseconds. "Cold" is the first time in a fresh JVM. "Warm" is the median of 10 later runs. A
window is 60 lines.

| Java, `HashMap.java` | today's lexer | tree-sitter | TextMate |
|---|---|---|---|
| Load the grammar | 19 | 59 | 95 |
| Open, colour the first window, cold | 3.0 | 47 | 63 |
| Open, colour every line, cold | 11 | 129 | 308 |
| Open, colour every line, warm | 1.8 | 23 (parse alone 5.4) | 100 |
| Colour a window again, nothing changed | 0.09 | 0.25 | 2.8 |
| Type one character, colour its window, first time | 0.21 | 4.5 | 2.9 |
| Type or delete one character, colour its window, median of 400 | 0.11 | 0.45 | 3.6 |
| The same, 95th percentile | 0.20 | 0.65 | 8.5 |
| Type `/*` a quarter down, colour its window | 0.1 | 1.4 | 1.5 |
| Then colour down to the last line | 0.8 | 5.3 | 91 |
| Java heap kept by the grammar, MB | 0.2 | 0.6 | 1.6 |
| Java heap kept by the open file, MB | 0.03 | 0.25 | 0.13 |
| C heap kept by the open file, MB | 0.01 | 1.90 | 0.02 |

| TypeScript, `types.ts` | today's lexer | tree-sitter | TextMate |
|---|---|---|---|
| Load the grammar | 17 | 65 | 107 |
| Open, colour the first window, cold | 2.9 | 69 | 165 |
| Open, colour every line, cold | 19 | 193 | 843 |
| Open, colour every line, warm | 2.5 | 41 (parse alone 11.1) | 401 |
| Colour a window again, nothing changed | 0.07 | 0.15 | 1.6 |
| Type one character, colour its window, first time | 0.31 | 10.0 | 4.2 |
| Type or delete one character, colour its window, median of 400 | 0.11 | 0.69 | 4.2 |
| The same, 95th percentile | 0.19 | 1.18 | 6.1 |
| Type `/*` a quarter down, colour its window | 0.1 | 18.4 | 1.4 |
| Then colour down to the last line | 1.6 | 14.8 | 447 |
| Java heap kept by the grammar, MB | 0.2 | 0.6 | 2.3 |
| Java heap kept by the open file, MB | 0.08 | 0.37 | 0.21 |
| C heap kept by the open file, MB | 0.02 | 4.01 | 0.02 |

How to read the rows:

- The lexer is the fastest and the least exact. It is the baseline, not a candidate.
- tree-sitter re-colours after a keystroke in under 1 ms at the median and under 1.5 ms at the 95th
  percentile. Typing `/*` in TypeScript costs 18 ms because the rest of the file becomes one comment and
  the parser reports an error over it.
- TextMate re-tokenizes every visible line each frame, as today's `Highlights` does with the lexers. That
  costs 1.6 to 2.8 ms per frame. A TextMate engine would need a cache of tokens per line on top.
- An edit that changes the meaning of everything below it (opening a comment) costs TextMate 91 ms in
  Java and 447 ms in TypeScript to reach the end. The minimap and a scroll to the bottom would pay it.
- Memory is the price of tree-sitter. The tree of a 5,000-line file holds 4 MB of C heap, and jtreesitter
  keeps a UTF-16 copy of the text on the Java side.
- Cold numbers include JIT warm-up and FFM linking. The first file opened pays 47 to 69 ms before the first
  window is coloured with tree-sitter.
- The measured heap and C heap are retained after a GC. They were measured warm, by replacing the open file
  with an empty one. The C heap comes from `malloc_zone_statistics`, which is macOS only.
- The `maxRSS` lines in `results.txt` are the whole JVM. Its heap was set to `-Xmx2g`, so they say little.

The two engines also disagree on what they see. In `HashMap.java` line 644, `((TreeNode<K,V>)p)`,
TextMate's Java grammar tokenizes `<` and `>` as comparison operators. tree-sitter reads a generic cast
and colours `K` and `V` as types. tree-sitter parsed both files with no error node before any edit.

## What each option costs

### A. tree-sitter through FFM

- **Binding.** `io.github.tree-sitter:jtreesitter:0.27.0` on Maven Central, MIT, compiled for Java 23. Its
  only dependency is `jspecify` (annotations). It uses FFM with no JNI, so it needs
  `--enable-native-access=ALL-UNNAMED`. Lotuspad's launcher already passes that flag for
  `lotus.desktop.Objc`.
- **JPMS.** The jar has no `module-info` and no `Automatic-Module-Name`. On the module path its name comes
  from the file name (`jtreesitter`). Lotuspad runs on the class path, so this costs nothing today. A
  modular `lotus-syntax` would `requires jtreesitter` and get a warning about the derived name.
- **Native libraries.** Nobody ships `libtree-sitter` prebuilt. The tree-sitter release has CLI binaries
  only. The core compiles from one file, `lib/src/lib.c`, which includes the rest. A grammar is
  `parser.c`, plus `scanner.c` for some. `fetch.sh` builds all three with `cc -O2 -fPIC -shared`, and
  needs no CMake and no tree-sitter CLI. A grammar library links only `libSystem` (checked with
  `otool -L`). On this Mac, building the core and both grammars took 2.3 s for arm64 and 2.4 s for x64.

  | Library | macOS arm64 | macOS x64 |
  |---|---|---|
  | `libtree-sitter` 0.27.2 | 237 KB | 229 KB |
  | `libtree-sitter-java` 0.23.5 | 447 KB | 427 KB |
  | `libtree-sitter-typescript` 0.23.2 | 1,455 KB | 1,419 KB |

  The x64 libraries were built here with `cc -arch x86_64` but not loaded, because no x64 JDK was
  available. Windows and Linux builds were not tried. Grammar sources already export the entry point with
  `__declspec(dllexport)` on Windows, and the core ships `tree_sitter.def`.
- **Loading.** jtreesitter looks for the core in this order: `NativeLibraryLookup` services, then the
  system's library search for `libtree-sitter.dylib`, then `System.loadLibrary` on `java.library.path`.
  The spike's `Natives` class is such a service and opens the core by absolute path. Each grammar opens
  with `SymbolLookup.libraryLookup(path, Arena.global())` and `Language.load(lookup, "tree_sitter_java")`.
  No search path needs setting.
- **Queries to scopes.** A capture such as `@function.method` maps to `entity.name.function` through a
  table of 26 rows (`TreeSitterEngine.SCOPES`), longest dotted prefix first. With it, `SyntaxTheme` colours
  tree-sitter tokens as it colours the lexers' tokens.
- **Precedence.** tree-sitter-java's query starts with `(identifier) @variable` and refines later
  (`@constant` for `TREEIFY_THRESHOLD`). The spike paints inner nodes over outer ones, and a later pattern
  over an earlier one for the same node. With that rule the Java file reads right. In TypeScript, imported
  constants such as `DIRTY` come out as types, because the JavaScript query's regex patterns were ordered
  for a first-match rule. Other consumers use other rules, so the queries we ship must be written for
  ours.
- **Query quality.** The queries in the grammar repositories are small (2 KB for Java). They do not mark
  field accesses or declarations. Richer ones exist in nvim-treesitter (Apache-2.0, with Neovim-only
  predicates such as `#lua-match?` and `; inherits:`) and Helix (MPL-2.0). Zed's are GPL-3.0-or-later
  (`crates/languages`), so we cannot copy them.

### B. TextMate grammars in pure Java

- **Library.** Eclipse tm4e (`org.eclipse.tm4e.core`), EPL-2.0. It is a port of `vscode-textmate`. Regexes
  run on joni, a Java port of Oniguruma (MIT), with jcodings (MIT).
- **Distribution.** tm4e is published on Eclipse's p2 update site only, not on Maven Central. Central has
  third-party copies. The newest, `org.netbeans.external:org.eclipse.tm4e.core-0.14.1:RELEASE320`, is seven
  releases behind and declares no dependencies. We would vendor the jar or host it in our own repository.
- **Dependencies.** joni 2.2.6, jcodings 1.0.63 and snakeyaml-engine 2.10 from Central, plus gson, which
  Lotuspad already has (2.15.0). With tm4e they add 2.6 MB of jars, 1.76 MB of it jcodings. The tm4e
  manifest also requires Batik for CSS themes. Tokenizing ran without Batik on the class path.
- **JPMS.** tm4e has `Automatic-Module-Name: org.eclipse.tm4e.core`. joni, jcodings, gson and
  snakeyaml-engine have `module-info`. It fits the module path better than jtreesitter does.
- **Grammars.** tm4e's language pack holds 76 of VS Code's grammar files for 50 languages (a 966 KB jar).
  A grammar is a JSON file that runs on every platform. Scope names already match `SyntaxTheme`.
- **What it cannot do.**
  - It builds no tree, so it cannot give an outline, selection by syntax node, folding by structure, or
    indentation by structure.
  - It reads one line at a time with regexes, so code that needs more context is guessed (the generic cast
    above).
  - An edit that opens a comment or a string re-tokenizes everything below it (91 ms and 447 ms above).
  - It can embed languages when a grammar includes another (`source.js` in HTML, fenced code in
    Markdown), but it cannot tell where an embedded language ends any better than its regexes can.

## Why not TextMate

TextMate grammars are the cheapest way to colour many languages. They are data, they run everywhere, and
VS Code has one for every language. But they cost more per keystroke than tree-sitter, they cost far
more after an edit that changes the meaning of what follows, and they give no tree. Without a tree, task
5.4 (outline, selection by syntax node, embedded languages) is not possible, and the outline would wait
for a language server.

TextMate would win if shipping native code turned out to be the bigger problem. That means five builds
per grammar, signing, and crashes that kill the JVM. The spike says that the build is a few seconds of `cc` per grammar
and per platform. The rest is in the risks below.

## The later tasks, weighed

| Task | With tree-sitter | With TextMate |
|---|---|---|
| 5.2 Incremental parsing in the highlighter | `Tree.edit`, then `parse(text, oldTree)`, then `getChangedRanges`. Measured under 1 ms per keystroke | Line states exist already (`Highlights`). A token cache is still needed for the 1.6 to 2.8 ms per frame |
| 5.3 A grammar per language | A row of data (repository, tag, SHA-256, files), a build in CI, and a query to write or port. A small model can do it with a snapshot test | Copy one JSON file |
| 5.4 Outline, selection by node, embedded languages | Tags queries, `Node.getParent`, injection queries with `Parser.setIncludedRanges` | Not possible without a tree |
| 7.1 Packages for three platforms | Natives per OS and architecture, like Skija's jars today | Nothing per platform |
| 7.4 Extensions that add languages | A third-party native library is code we run unchecked. On macOS, the hardened runtime that notarisation requires refuses it unless library validation is turned off. Grammars compiled to WebAssembly are the way out (the core has `wasm_store.c`). Not measured | A grammar is data. Safe |

## Packaging plan

One script, `lotus-syntax/natives/build.sh <os> <arch>`, reads the grammar table, fetches the pinned
tarballs, checks their SHA-256 (as `fetch.sh` does), and compiles the core and each grammar. A CI job runs
it once per target and publishes one jar per target, `lotus-syntax-natives-<os>-<arch>`, holding the
libraries under `natives/<os>-<arch>/`. That is the pattern Skija's `skija-macos-arm64` jars follow.

| Target | Compiler | Library names | Where the package puts them | Tried here |
|---|---|---|---|---|
| macOS arm64 | Xcode `cc -arch arm64` | `libtree-sitter*.dylib` | `Lotuspad.app/Contents/Resources/lib/native/`. `build-app.sh` already picks per-arch Skija jars | Built and run |
| macOS x64 | Xcode `cc -arch x86_64` on the same Mac | `.dylib` | Same | Built, not run |
| Windows x64 | MSVC `cl /O2 /LD`, or clang-cl | `tree-sitter*.dll` | Beside the jars in the installer | No |
| Linux x64 and arm64 | `gcc -O2 -fPIC -shared`, on an old glibc so the result runs on older distributions | `.so` | Beside the jars in the package | No |

At start, a `NativeLibraryLookup` service in `lotus-syntax` opens the core from the app's own directory
(the spike's `Natives`). The grammar table gives each grammar's file. If a library is missing or fails to
load, that language falls back to its lexer and the app keeps running. When 7.2 signs and notarises the
macOS app, each `.dylib` is signed with the app's identity, so library validation accepts it.

## The interface 5.2 should build

5.2 also needs 1.4, which moves the editor onto `Rope`, `Delta` and `Change` from task 1.1 (branch
`task/text-model`, not merged). The signatures use those types, so they are written here, not compiled.
Offsets are UTF-16 units, as in 1.1. tree-sitter reads UTF-16 (`InputEncoding.UTF_16LE`), so a byte offset
is twice a `Rope` offset and no conversion is needed.

Pure values, in `lotus.api` (only `java.base`):

```java
/** A span of one line named with a TextMate scope, in UTF-16 units from the line's start. Value. */
public record ScopeToken(int start, int end, String scope) {}

/**
 * The syntax colours of one version of a document, line by line. Immutable; a new version shares every line
 * an edit did not touch. Value. Laws: ColoursLawsTest.
 */
public final class Colours {
    public static Colours none(int lineCount);
    /** Today's lexers, run over the whole text. The fallback when a language has no grammar. */
    public static Colours of(Highlighter lexer, Rope text);
    public long version();
    public int lineCount();
    /** Sorted, not overlapping, inside the line. */
    public List<ScopeToken> line(int line);
    /** Follows an edit before any parse. Lines after it move; the edited lines keep their old tokens, clipped. */
    public Colours map(Change change);
    /** Splices what a parse found. A patch older than this version changes nothing. */
    public Colours patch(Patch patch);

    /** Lines firstLine.. of the document at version, as a parse coloured them. */
    public record Patch(long version, int lineCount, int firstLine, List<List<ScopeToken>> lines) {}
}
```

`Node.Editor` takes `Colours` and a `Function<String, Style>` (the scope's style from `SyntaxTheme`,
memoised) in place of `Highlighter`. The lexers keep working through `Colours.of`. `Highlights` and its
`Arrays.mismatch` go away, as 1.1 planned.

The engine, in a new module `lotus-syntax` (package `lotus.syntax`, OOP shell):

```java
/** A language tree-sitter can parse, as listed in grammars.json. Value. */
public record Grammar(String name, String scope, List<String> extensions, String symbol, String library,
                      String highlights, Optional<String> injections, Optional<String> tags) {}

/**
 * Parses open documents with tree-sitter and answers questions about them. Owns native memory (parsers,
 * trees, queries) and confines it to one thread of its own. Callable from any thread; every method blocks
 * until that thread answers, so callers run it inside a Cmd. Closing it frees every tree; closing twice
 * does nothing.
 */
public final class SyntaxHost implements AutoCloseable {
    public static SyntaxHost start(Path natives, List<Grammar> grammars);
    public Optional<Grammar> grammar(Path file);
    /** Parses the whole text and colours every line. */
    public Colours.Patch open(Path file, Grammar grammar, Rope text, long version);
    /** Edits the tree, parses again from it, and colours the changed ranges and the edited lines. */
    public Colours.Patch change(Path file, Change change, long version);
    /** The smallest named node strictly around the selection (5.4). */
    public Optional<TextRange> enclosing(Path file, long version, TextRange selection);
    /** Declarations from the tags query (5.4). */
    public List<OutlineItem> outline(Path file, long version);
    public void forget(Path file);
    @Override public void close();
}
```

Lotuspad reaches it through a `SyntaxPort`, the same shape as `LanguagePort`, so tests can script it. On
`Pad.Edit(change)`, `update` sets `doc.colours = doc.colours.map(change)` and returns a `Cmd` that calls
`change`. The result comes back as `Pad.Parsed(file, patch)`, and `update` applies `patch`. The frame
after a keystroke shows the old colours moved with the text, and the next one shows the new ones.

The model holds `Colours` and never a tree. A jtreesitter `Tree` holds native memory in a shared `Arena`
that only `close()` frees, and it is not safe to read from two threads. A `Tree` in the model would leak with every
version dropped, and the view would read it from the UI thread while the engine edits it. `Colours` is
plain Java data, and the tree stays with the object that owns it.

## Laws for 5.2

Each is a property test, as `CLAUDE.md` requires.

| Law | What it checks |
|---|---|
| Incremental equals from scratch | For random texts and random edit sequences, `open` then each `change` patch gives the same `Colours` as `open` on the final text. It runs the real engine on the Java and TypeScript grammars |
| Tokens are well formed | In every line, tokens are sorted, do not overlap, and lie inside the line |
| `map` follows `Delta` | `c.map(identity) == c`. Mapping through two changes equals mapping through their composition, for lines outside both edits |
| `patch` is idempotent and ordered | `c.patch(p).patch(p) == c.patch(p)`. A patch older than `c.version()` leaves `c` unchanged |
| The lexer bridge | `Colours.of(lexer, text)` holds the tokens `Highlights.full` gives today |
| Every capture has a scope | Each capture name in each shipped query maps to a scope or is listed as uncoloured |
| `enclosing` grows | Its result strictly contains the selection, and repeating it reaches the root |

## Risks

1. **A native crash kills the JVM.** A bug in a grammar's scanner is a segmentation fault, not an
   exception. Pin grammar versions, fuzz the grammars we ship in CI, and give each parse a deadline with
   the progress callback of `Parser.Options`.
2. **Leaked trees.** jtreesitter frees a `Tree` only in `close()`, with no `Cleaner`. A tree from a full
   parse holds 1.9 to 4 MB of C heap for the files above. Keep trees inside `SyntaxHost`.
3. **The text is copied at each parse.** `parse(String)` encodes the whole text, and the `Tree` keeps the
   bytes (the 0.25 to 0.37 MB of heap above). That is O(n) per keystroke. It is cheap at 5,000 lines, but
   1.14 removes the 16 MB limit. Parsing from a `ParseCallback` that reads `Rope` chunks avoids the copy.
   The `Tree` then has no text, and jtreesitter's `#eq?` and `#match?` predicates call
   `requireNonNull(node.getText())`. 5.2 must pass its own predicate callback
   (`QueryCursor.Options(BiPredicate<QueryPredicate, QueryMatch>)`) that reads from the `Rope`.
4. **Version drift.** jtreesitter 0.27 binds core language version 15 and accepts grammars from 13 up.
   Both grammars measured are version 14. Bump the binding, the core and the grammars together, and pin
   them in one table.
5. **Queries are ours to maintain.** The upstream ones are thin, and precedence rules differ between
   consumers. The snapshot tests of 5.3 are the guard.
6. **Extensions (7.4) cannot ship native code safely.** WebAssembly grammars or a TextMate engine for
   extension languages are the options. Neither was measured.
7. **Cold start.** The first file opened costs 47 to 69 ms before its first window is coloured. Parse in a
   `Cmd` and show the lexer's colours, or none, until the first patch.
8. **Windows and Linux are unbuilt.** The plan above is untested on both. 7.1 should build them first.

## What the spike did not do

- It built and ran tree-sitter on macOS arm64 only, and built the x64 libraries without loading them.
- It ran no embedded language, no injection query, no tags query and no `ParseCallback`.
- It measured no WebAssembly grammar and no files larger than 5,302 lines.
- It cached no TextMate tokens per line, so TextMate's per-frame cost is the same design as today's lexer.
- It wrote no public type and no property test. The types depend on `Rope` and `Change`, which are not on
  `main`.

## Reproduce

```bash
mvn -q -pl lotus-pad -am compile
spike/syntax/fetch.sh
spike/syntax/run.sh
spike/syntax/run.sh ts java spike/syntax/work/samples/HashMap.java dump 631 649
spike/syntax/run.sh tm typescript spike/syntax/work/samples/types.ts dump 3000 3006
```

`fetch.sh` downloads every jar and tarball into `spike/syntax/work/` (ignored by git), checks each
SHA-256, and compiles the native libraries. `run.sh` with no arguments runs the 18 measurements. With
arguments it runs one, and `dump` prints the tokens of a range of lines with their scopes.
