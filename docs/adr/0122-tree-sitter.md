# 122. Tree-sitter: a syntax tree per document, read off the UI thread, language by language

> Vietnamese reader copy: [0122-tree-sitter.vi.md](0122-tree-sitter.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Proposed
- **Context:** Lotuspad colours code with hand-written keyword lexers that work line by line (`Highlighter`, `lotus.pad.syntax.Languages`). They know no grammar, so they cannot tell a type from a variable, a call from a field, or where a block ends. Folds and Expand Selection come from the language server when it runs (ADR 0120); with no server only indentation and brackets are left. The earlier study (`docs/research/syntax.md`) chose Tree-sitter over TextMate grammars but measured on another machine and built nothing in the product. This ADR measures again on this machine with the jtreesitter binding Lotuspad would ship, decides where the engine lives and how it reaches the editor, and builds the smallest slice: Java, off by default. Rule 7 (a key's cost stays flat in the file's length, ADR 0116) is the bar.

## Decision

- **The engine is its own module, `lotus-syntax`.** It requires `lotus-api` and `io.github.tree-sitter:jtreesitter` 0.27.0 (FFM, Java 22+), and nothing in `lotus.core`, `lotus.kit` or Lotuspad. It runs on the class path for now: jtreesitter's jar has no module descriptor, so naming it as an automatic module fails the build's `-Werror`. `lotus.api`, `lotus.core` and the other core modules stay free of native code.
  - `Grammar` is a value: the name of a language, its library (`tree-sitter-java`), its entry symbol (`tree_sitter_java`), its root scope (`source.java`) and the node types that fold.
  - `Reader` is one grammar's compiled language and queries. It reads a `Rope` into a tree, again from a previous tree after an edit, and answers the captures in a byte range.
  - `SyntaxTree` is an immutable value: a text, the tree read from it, and the reader. `next(after)` reads the text after an edit from this tree; `spans(first, last)` gives a window's coloured runs; `folds()` gives `FoldRanges`; `around(at)` gives Expand Selection's ranges; `settled()` reads it whole again if the tree has an error.
  - `TreeColours` is a `Highlighter.Parsed` over a tree and a scope-to-style function.
  - `TreeSitter` finds the libraries, once per folder.
- **Our own highlight queries, with TextMate scopes as capture names.** A capture is named `keyword.control`, `entity.name.type`, `string.quoted` and so on, so the same `SyntaxTheme` styles a tree and a lexer, imported themes included. A scope is styled as the lexers' palette asks for it (`keyword.control.java` inside `source.java`). Capture names that start with `_` are helpers and paint nothing. Among overlapping captures the smallest wins, and among equal ones the pattern written later (`Painter`).
- **Predicates are checked in Java, against the text.** jtreesitter checks `#match?` and `#eq?` against the text it collected while parsing. A tree read through a callback after an edit holds only part of it, and the check then throws or answers wrong. `TextChecks` reads each pattern's predicates out of the query source, blanks them byte for byte (so offsets and line numbers stay), and checks them against the `Rope` for each match. `#match?`, `#eq?`, `#any-of?` and their `not-` forms are supported.
- **The `Highlighter` contract gains `Parsed`, and `Highlights` carries it through edits.** A lexer colours a line from the state the line before left. A parsed highlighter colours any window of one version of a text at once: `text()` is the version it read, `lines(first, last)` its colours, and `fallback()` the line highlighter for what it has not read. `Highlights.rows` asks a `Parsed` for the window when the editor shows the text it read. In the frames between an edit and the next tree it carries the last colours by `Lines.changed`: lines before the edit keep theirs, lines after move by the lines the edit added, and an edited line keeps the old colours of its line, cut to its new length. The editor never waits for a parse and never draws an uncoloured frame. A text that is not a rope falls back to the lexer. The memo keeps the lines it already has, as it does for lexers.
- **`Assist.Structure` is filled from the tree when no server fills it.** Folds are the nodes of the grammar's fold types that span more than one line. A range ends a line early when its closing bracket stands alone on its line, as ADR 0120's ranges do. Folds are worked out once the text rests (300 ms, `Decor.REST`) and moved by `FoldRanges.edited` in between. Expand Selection's ranges are the named nodes around each caret, smallest first, each strictly larger than the one before, ending with the whole text; they answer the editor's `SelectionRanges.Ask` at once. A server's answers win where it gives them.
- **Threading: every read is a `Cmd`; the model holds values.**
  - `Trees.follow` runs after each message. When the shown document's language has a grammar and its tree is not of its text, it starts one read at a time per document, `Cmd.perform` on a virtual thread, from the last tree. The answer comes back as `Trees.Read(doc, text, tree)`. A read whose text is no longer the document's is still kept, because it is the nearest tree, and the next one starts from it.
  - When the text rests, `Trees.Rested` settles the tree and works out the folds in another command.
  - Views and `update` touch no native call. They read `SyntaxTree`s held in `Decor.State`, and `spans` is a query over an immutable tree.
  - A tree lives in native memory and is freed by a `Cleaner` when its value is unreachable. Native memory does not press the heap, so each superseded version waits for a collection. `SyntaxTree` therefore asks for one (`System.gc` on a virtual thread) whenever 256 more trees are held than at the last ask.
  - A fresh `Parser` reads each version: a parser reading through a callback keeps every chunk it read in its own arena until it is closed. Creating one costs microseconds.
- **Packaging: one core library and one library per grammar, found in a folder.**
  - jtreesitter looks for the core through `NativeLibraryLookup` services, then `libtree-sitter` on `java.library.path`. `lotus-syntax` registers `Natives`, a lookup that reads the folder `TreeSitter` was given.
  - A grammar is loaded with `SymbolLookup.libraryLookup(path, Arena.global())` and its `tree_sitter_<name>` symbol.
  - The folder is `-Dlotus.syntax.natives` or `LOTUS_TREE_SITTER`. In a package it will be the app's own: `Contents/Resources/lib/tree-sitter` on macOS, and `lib/tree-sitter` beside jpackage's runtime on Linux and Windows. The launcher passes `-Dlotus.syntax.natives`.
  - The libraries are built from the tagged C sources (core 0.27.2, `tree-sitter-java` 0.23.5, `tree-sitter-typescript` 0.23.2) with `cc -O2 -fPIC -shared` and stripped. Each release runner builds them for its own platform, as it builds the app: macOS arm64 and x64 with clang, Linux x64 with gcc, Windows x64 with MSVC or clang-cl. The `.dll`s are named without the `lib` prefix, which is what `System.mapLibraryName` gives.
  - On macOS every `.dylib` is signed with the app's Developer ID and hardened runtime by `sign-app.sh`, which already signs every file in `Contents`, and notarized with the app.
  - `build-app.sh` and `app-image.sh` will copy the folder in, and `train-aot.sh` will open a Java file with the setting on, so the AOT cache holds jtreesitter's classes and the FFM downcalls already linked.
  - Each grammar is a library of its own, so a language can be added without touching the others. Its queries are resources of `lotus-syntax`.
- **Fallback: the lexers stay.** No folder, no core, or no grammar: the first read answers empty, `Trees.State.missing` is set, nothing is read again in that session, and every editor keeps its lexer as before. A language with no grammar in `Trees.GRAMMARS` is never read. A parse that fails or times out leaves the last tree, or the lexer.
- **Rollout: language by language, behind a setting.** `tree_sitter` (Settings › Editor › Highlighting, "Read code with Tree-sitter") is off by default. With it on, only the languages in `Trees.GRAMMARS` are read, and Java is the first. TypeScript and JavaScript come next once their queries are ours and the samples parse without errors, then the languages Lotuspad has lexers for, one grammar per change, each with its query and a laws test. The setting becomes on by default once packaging ships the libraries on the three platforms and a release has run with it. The lexers are deleted only when every language they serve has a grammar.
- **Not in this slice.** With a tree, bracket colouring by depth (`Rainbow`) is not applied. Colours come from the tree only, not from a merge with the server's semantic tokens: semantic tokens still paint over them through `Paints`, as they do over the lexers. Injections, such as Javadoc and strings holding other languages, are not done. Packaging is described here, not wired.

## Laws

- `SyntaxTreeLawsTest` (jqwik, 200 tries each, on texts built from whole and broken Java pieces and random edits; skipped where `LOTUS_TREE_SITTER` names no libraries):
  - Reading a text again from the last tree after each of the edits, then settling, gives the tree read from scratch, node for node (type, error flag, range).
  - A window's colours are the same through incremental reads as when the final text is read once.
  - A line is coloured the same in every window that holds it.
  - The ranges around a place hold it, each strictly larger than the one before, up to the whole text.
  - Folds lie inside the text and fold at least one line.
- `PainterLawsTest`:
  - Spans are well formed and cover each line once.
  - The smallest capture wins, and the later pattern among equal ones.
  - A line's spans do not depend on the window.
- `TextChecksLawsTest`:
  - The stripped source keeps the byte length and every newline.
  - A pattern with no predicate always holds.
  - Each `not-` form is the opposite of its own.
- `ParsedHighlightLawsTest` (`lotus.core`, a fake `Parsed`):
  - The text it read is coloured by its own lines.
  - Through an edit, lines outside it keep their colours, and edited lines keep theirs, cut to their length.
  - Asking a window again, or a moved one, gives the same lines.
- `TreesTest` (headless Lotuspad):
  - It is off by default.
  - With no libraries the lexer stays, and nothing is asked again.
  - A Java file is coloured from its tree, read again after an edit, and the colours are the same instance between frames.
  - It folds by the tree once the text rests.
  - Expand Selection grows by the tree when no server serves the file.

## Numbers

An Apple M3 Pro, Corretto 25.0.4 (GraalVM's JVM loaded the libraries 10 times slower), libraries built here for arm64. The texts are real code joined into files of about 1k, 10k and 50k lines: Java from the JDK's sources, TypeScript from zod (its newest `schemas.ts` uses variance annotations that grammar 0.23.2 cannot read, so those samples leave it out). Each value is the median of 400 one-character edits (typed, then deleted) spread over the file, over three fresh JVMs; the load average was 3 to 5. All times are in ms. A "keystroke" is the edit, the reread and the 80-line window query together.

| | Java 1k | Java 10k | Java 50k | TS 1k | TS 10k | TS 50k |
|---|---|---|---|---|---|---|
| Load core, grammar, queries | 70–90 | 70–90 | 70–90 | 80–130 | 80–130 | 80–130 |
| First read (cold JVM) | 8.6 | 29 | 87 | 10.6 | 35–40 | 132–153 |
| Read from scratch (warm) | 2.0 | 17.5 | 74 | 3.6 | 25 | 122–134 |
| Reread after one char, whole string | 0.17 | 0.76 | 3.5 | 0.17 | 0.87 | 3.7–4.2 |
| Reread after one char, rope callback | 0.17 | 0.18 | 0.35 | 0.17–0.2 | 0.37–0.46 | 1.1–1.4 |
| Window query, 80 lines | 0.30 | 0.20 | 0.20 | 0.60 | 0.5 | 0.5 |
| Keystroke, whole string | 0.52 | 1.04 | 3.85 | 0.83 | 1.5 | 4.5–5.1 |
| Keystroke, rope callback | 0.40 | 0.37 | 0.55 | 0.8 | 0.9–1.1 | 1.7–2.1 |
| Characters the callback reads | 8,192 | 8,192 | 16,384 | 4,096 | 4,096 | 4,096 |

- **Passing the whole text as a string costs O(n) per key.** jtreesitter encodes and copies it each time. Through a callback over the rope, Tree-sitter reads only the chunks near the edit (4 to 16 KB here). Lotuspad reads through the callback.
- **Flat or not.** The Java reread is 0.17 → 0.18 → 0.35 ms from 1k to 50k lines. The TypeScript one grows (0.17 → 1.3 ms) though it reads only 4 KB; the grammar is larger and its trees deeper. The window query is flat in both. Off the UI thread, the UI thread pays only the window query and the hand-off. That was flat at 0.22–0.25 ms for Java and 0.6 ms for TypeScript, against a synchronous read on the UI thread of 0.66, 1.07 and 4.07 ms (Java) and 0.9, 1.5 and 5.2 ms (TypeScript). From the key to the colours of the new tree it was 0.49, 0.47 and 0.67 ms for Java, and 0.89, 1.09 and 1.9 ms for TypeScript.
- **The first window query in a JVM costs 25 to 70 ms** while the JIT compiles it. The AOT training is what removes it.
- **`lotus-syntax`'s own bench (`SyntaxBench`, the slice's code, Java, one JVM per file).** Reading again from the last tree takes 0.28, 0.34 and 0.36 ms (p95 0.9, 1.0, 0.8). The 80-line window takes 0.29, 0.33 and 0.22 ms. A keystroke takes 0.58, 0.75 and 0.58 ms (p95 2.7, 2.0, 1.7). Folds of the whole file take 1.2, 8.9 and 29 ms (178, 1,506 and 6,160 ranges), which is why they are worked out only when the text rests, off the UI thread. Ranges around a place take 0.01 to 0.04 ms.
- **Memory held per open file.** One tree in native memory is 0.67, 6.05 and 23 MB for Java, and 1.4, 9.3 and 46 MB for TypeScript; the text's UTF-16 copy on the heap adds 0.11, 1.0 and 4.05 MB. A superseded version keeps only the nodes it does not share with the next: 25, 32 and 73 KB for Java, and 40, 95 and 340 KB for TypeScript. At TypeScript 50k, 400 versions held 133 MB until they were collected, hence the ask for a collection every 256 trees: in the bench, at most 154 trees were held, against 360–407 without it. One parser reused for callback reads grew 4 to 43 MB per 400 edits, all freed when it closed, hence a fresh parser per read. Reading whole strings with one parser held about 3 MB of caches, whatever the count.
- **Size each library adds** (stripped; arm64 and x64): the core is 217 and 211 KB, Java 446 and 426 KB, TypeScript (one of its two grammars) 1,454 and 1,418 KB. Each builds in under 1.5 s. The Java grammar links only `libSystem`. The x64 libraries were built but not loaded, as there is no x64 JDK on this machine. Linux and Windows were not built here.

## Consequences

- Java gets colours that know the grammar, folds and Expand Selection with no server, behind a setting. A keystroke costs under a millisecond on the UI thread at 50k lines.
- Memory is the cost. A 50k-line TypeScript file holds about 50 MB of native memory. A cap on the size Tree-sitter reads (for example 200k lines or 20 MB, beyond which the lexer stays) and the native bytes held per document are still to set, with `LongBench` numbers, before the setting is on by default.
- `lotus-syntax` is a native dependency that Lotuspad's packages must carry and sign on four targets. Until they do, the setting finds nothing in a package, and the lexers stay.
- Error recovery is not incremental-stable: an edit through broken text can recover differently from a fresh read. `settled()` rereads such a tree whole when the text rests, so colours may change once, 300 ms after typing stops in broken code.
- Each grammar's query is ours to keep. A grammar's new release can rename node types; the laws and a sample file per language catch it.
