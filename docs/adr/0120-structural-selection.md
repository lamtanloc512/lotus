# 120. Expand Selection and folds by syntax, from the language server until Tree-sitter

> Vietnamese reader copy: [0120-structural-selection.vi.md](0120-structural-selection.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Proposed
- **Context:** The editor folds by indentation only (`Folds`, ADR 0010), so a Java method whose brace stands on its own line, a multi-line comment or a `#region` has no fold, and it has no way to grow a selection by syntax (VS Code's Expand Selection, Zed's Select Larger Syntax Node). Lotuspad has no syntax tree of its own; Tree-sitter is planned, not built. The language servers it already runs know both: `textDocument/foldingRange` and `textDocument/selectionRange`. Whatever is done must keep a keystroke's cost flat in the file's length (ADR 0116) and work with several carets (ADR 0010, task 1.6).

## Decision

- **What a language says of the text is one value on the editor.** `Node.Editor.Assist` gains `Structure`: the fold ranges (`lotus.api.FoldRanges`), what to send when Expand Selection needs ranges (`onSelectionRanges`), and the program's answer (`selectionRanges`, a `lotus.api.SelectionRanges`). With none of it an editor behaves as before. A Tree-sitter engine later fills the same value; nothing in the runtime knows where it comes from.
- **`FoldRanges` is a value in normal form.** Sorted by header, one range per header (the longest), any two nested or apart (one may start on the line another ends on, as an `else` branch does); a crossing range is left out. `at` and `heads` are a binary search, so the gutter asks each visible row in O(log n) and allocates nothing. `Folds` gains overloads that take them and fall back to indentation when they are empty: the gutter's chevrons, a press on one, ⌥⌘[ and ⌥⌘], fold all, and the folds a restored workspace closes all read them. Closed folds stay the runtime's and move with edits as they did (`Folds.map`).
- **The ranges follow the text by its lines, never by re-reading it.** Lotuspad asks `foldingRange` in the command that already asks inlay hints and semantic tokens (`Decor`), when a document is shown and again once its text rests 300 ms after edits, and always for a served file. Until the next answer, `FoldRanges.edited(before, after)` carries them: from the ropes' common prefix and suffix (the walk down to the edit) it finds the lines the edit replaced and the shift, keeps ranges before, moves ranges after, drops a range whose header was replaced, and ends a range whose last line was replaced where the edit's lines end. An edit that adds or removes no line returns the same instance, so typing inside lines costs nothing at all; one that does costs the number of ranges, as moving the hints and marks already did. An answer for a text that is no longer the one asked about is dropped, as every `Decor` answer is.
- **Expand and Shrink Selection are runtime commands, as folding is.** `EditKeys.ExpandSelection` and `ShrinkSelection`: ⌃⇧⌘→ and ⌃⇧⌘← on macOS (VS Code's, and Zed's on macOS), Shift+Alt+→ and Shift+Alt+← on Windows and Linux. ⌥↑ and ⌥↓ stay Move Line, which they already are on every platform. Both act on every selection. The palette, the Edit menu (macOS) and the Selection menu press the keys, like the editor's other commands.
- **Each selection keeps its chain; a pure machine climbs it.** `Climb` (in `lotus.core`) is `Idle`, `Asking` (the question, the text and selections asked about, when) or `Climbing` (the text and selections it left, one `Chain` per selection: the origin selection, the ranges it grew through, the level it is at). The `Area` holds it. A chain holds while the editor shows the text and the selections it left; any edit or caret move by the user makes them differ, so nothing has to clear it. Expand on a holding chain goes up a level and asks nothing; Shrink goes down, and at the bottom gives back the very selection it started from, direction included. Selections that grow into each other are made one, and then the chains are dropped.
- **The server is asked once per climb, and never waited on for long.** Expand with no chain: an editor with `onSelectionRanges` sends a `SelectionRanges.Ask` (the text and the start of each selection) and waits; a second press while waiting does nothing; after `Climb.WAIT` (1 s) a press grows by the editor's own rules instead. The program answers with `selectionRanges`; the runtime applies an answer once, and only if it answers that very question and the text and selections are still the ones asked about. Each chain keeps only the server's ranges that hold the level before and are larger, smallest first, so a wrong answer cannot break the laws. Past the server's last range, a chain grows by the editor's rules. Lotuspad asks `selectionRange` with every position in one request (`LspPolicy.Kind.SELECTION`, passive: superseded by the next, 10 s budget); a file no server serves, or a question that fails, is answered with no ranges at once.
- **Without a server, the text's shape.** `Structural.grow` gives the smallest range that holds a selection and is larger, among: the word it is in (by code points); the inside of the string around it, then with its quotes (quotes pair on one line, `\` escapes); the inside of the nearest brackets around it, then with them; its lines from their first character that is not blank; the indented block around it, then that block with the line that heads it, level by level; the whole text. Brackets are read at most 1 M characters each way, blocks at most 20,000 lines each way. It runs only on a press, never per key or per frame.
- **The client declares what it handles.** `foldingRange` with `lineFoldingOnly`, and `selectionRange`; a server that does not offer them is not asked.

## Laws

- `FoldRangesLawsTest`: `of` gives the normal form whatever the order and is idempotent; `at` finds exactly a header's range; `around` is the innermost range holding a line; an edit that adds no line gives the same instance; ranges before an edit stay and ranges after it move by the lines it added, in normal form, inside the text.
- `DecorLawsTest.foldingRangesOutsideAnEditStayOnTheirLines`: through any edit of a real text, a range wholly before or after the lines the edit changed heads and ends on the same lines of text as before.
- `StructuralLawsTest`: `grow` holds the range and stays in the text; it is larger unless the range is the whole text, which it gives back; neither end splits a surrogate pair.
- `ClimbLawsTest`: every selection after an expand holds the one before, whatever the server answered; shrinking as many times as one expanded gives back the selections expanding started from; an answer to another question, or after the selections moved, changes nothing.
- Headless: `ExpandSelectionTest` (the keys on macOS and Linux, every caret, a move or an edit forgetting the chain, asking once and climbing the answer, an old answer ignored, folds by given ranges and by indentation without), `StructureTest` (a scripted server: its folds replace indentation, an edit moves them and a stale answer is dropped, Expand asks once and climbs, a file no server serves grows by its shape, the commands in the palette and the Selection menu), `LspFeaturesTest` (what goes to the server and how its answer is read).

## Numbers

`FrameBench big` at 50,000 lines, keys typed at 90% of the file (`-Dbench.lines=50000 -Dbench.at=0.9`), an M3 Pro, raster paint; a key, in ms, median/p95, and the allocation per key; the two runs back to back on the same machine. Paint, which this change does not touch, moves the total by a few ms between runs; view, interaction and the allocation are the same within noise, about 60 KB more per typed key. The bench has no language server, so it measures what the change adds to every editor: the `Structure` field, the `Climb` in each `Area`, and the gutter asking `FoldRanges` (empty) before indentation.

| Scenario | Before: total | Before: view | Before: interaction | Before: alloc | After: total | After: view | After: interaction | After: alloc |
|---|---|---|---|---|---|---|---|---|
| typing | 10.84/14.11 | 1.15 | 1.07 | 2.07 MB | 10.79/13.87 | 1.16 | 1.07 | 2.13 MB |
| scroll | 10.15/13.12 | 1.04 | 0.88 | 1.47 MB | 8.79/10.48 | 0.85 | 0.75 | 1.47 MB |
| typing, wrapped | 12.02/18.53 | 1.21 | 1.03 | 2.01 MB | 9.72/11.34 | 0.85 | 0.82 | 2.01 MB |
| scroll, wrapped | 8.15/9.31 | 0.59 | 0.27 | 1.16 MB | 8.03/9.38 | 0.58 | 0.26 | 1.16 MB |

## Consequences

- A served file folds where its language does, and Expand Selection climbs the server's syntax at every caret with one request per climb; a file no server serves keeps indentation folds and grows by its shape.
- Typing costs what it did: no fold range is touched by an edit inside a line, and one that adds a line moves an array of two `int`s a range. Asking is per rest, as for hints and tokens.
- Not yet:
  - Folds of a range's kind (comments, imports, regions) are not told apart: no "fold all comments", no fold of imports on open.
  - `startCharacter` and `collapsedText` are ignored; the line is the unit, as declared.
  - A selection range answer is for the text the server last saw: a press right after a key may get ranges for the text before it; they are kept only where they hold the selection, so at worst a step falls back to the shape.
  - Tree-sitter will fill `Structure` itself, with no request and no wait; the runtime does not change.
- `lotus-studio` has its own editor and LSP client; this decision does not change them.
