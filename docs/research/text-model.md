# The editor's text model

> Vietnamese reader copy: [text-model.vi.md](text-model.vi.md).

Task 1.1 of the Lotuspad plan (epic E1): choose the structure behind an editor's text, decide what
`onChange` carries, and write the laws. December 2026. The types are in `lotus.api` (`Rope`, `Delta`,
`Change`) and their laws are property tests (`RopeLawsTest`, `DeltaLawsTest`). Task 1.1 moves no caller.
Task 1.2 put the tree inside `Rope` (section 7).

## What the code does today

The text is one `String` at every layer, so every keystroke costs time and memory in proportion to the
whole file:

- `Node.Editor` holds the text as a `String`, and `onChange` receives the whole new string. Lotuspad's
  `Pad.Edit(String)` stores it in `Pad.Doc.text`.
- `Interaction.areaEdited` compares old and new text with `String.equals`, then sends the new string. Undo
  keeps up to 1000 whole `TextEdit` snapshots, each with its own copy of the text.
- `Lines.of(edit.shown())` rebuilds the line index by scanning the text. `Editors.view`, `reveal`, `clamp`,
  `caretRect`, `Interaction.refresh` and `areaEdited` each do it, several times a frame. `Editors.maxX`
  also walks every line each frame to find the longest.
- `Highlights.rows` finds the first changed line with `Arrays.mismatch(memo.toCharArray(), text.toCharArray())`,
  which copies both texts on every frame.
- `LspClients` sends the whole text on every change (`TextDocumentContentChangeEvent(text)`).
- `Disk.MAX_BYTES` refuses files over 16 MB.

## The decision in five lines

1. The text is a `Rope`: an immutable balanced tree of chunks that shares unchanged subtrees between
   versions. Task 1.1 shipped a String-backed reference; task 1.2 put the tree inside the class.
2. `onChange` carries a `Change`: the text before, a `Delta`, and the text after.
3. A `Delta` is a sorted list of replacements `(from, to, text)` over the text before, in a normal form.
   It applies, composes (`then`), inverts and maps offsets.
4. Offsets are UTF-16 code units, as in `String`, `TextRange` and LSP's default encoding. Lines break at
   `'\n'` only.
5. Task 1.4 migrates callers in eight steps. `ui.editor(String, ...)` stays as an adapter until the last
   step, which deletes it.

## 1. The structure: a persistent rope

A rope is a balanced tree (a B-tree, fan-out around 8 to 16) whose leaves are immutable chunks of text,
about 512 to 2048 UTF-16 units each. Every node caches a summary of its subtree, which holds its length, its
number of `'\n'`, and the `String.hashCode` of its content (a hash of a concatenation can be computed from the
hashes and lengths of its parts). Summaries combine associatively, so `lineOf`, `lineStart`, `charAt`,
`slice`, `concat` and `replace` all run in O(log n). An edit builds O(log n) new nodes and shares the
rest with the version before. Undo then holds old versions at the cost of the nodes that changed. A view
can keep the text in its state, and a `Cmd` on another thread can read a version while the user types,
because nothing in a rope ever changes.

| Option | Why not |
|---|---|
| One `String` (today) | Every edit copies the file. Every consumer rescans it. |
| Piece table (VS Code's piece tree) | It appends to one add-buffer that all versions share. That buffer is mutable state hidden in a value, so cross-thread reads would need care. A persistent piece table still needs a balanced tree over the pieces with line summaries, which makes it a rope whose leaves point into buffers. Its main win, opening a file without copying it, does not apply here: we decode UTF-8 into UTF-16 on load either way. |
| Gap buffer (Emacs) | Mutable. Fast only near one point, so it fights several carets far apart. Old versions are full copies. |
| Persistent array of lines | Line access is direct, but a minified 10 MB file is one line, and every edit to it copies 10 MB. Bounding that needs chunks inside lines, which is a rope again. |
| A generic sum tree (Zed's `SumTree`) | The same idea, generalised over the summary type. One summary type is enough today. The display map (1.7) may want the generic tree; extracting it then changes no public type. |

Task 1.1 shipped a String-backed `Rope` (one `String` and an `int[]` of line starts, O(n) per edit) as
the **reference implementation**. Task 1.2 replaced the inside of the class and kept its public methods, the
target complexities written on each method, and `RopeLawsTest` and `DeltaLawsTest` unchanged. The old
class lives on in the test sources as `StringRope`, which the benchmark measures the tree against. Section 7
says what was built. No chunk ends between the two halves of a surrogate pair, so a per-chunk count of code
points stays exact if one is added.

## 2. What `onChange` carries: a `Change`

```java
public final class Change {            // built only by Change.of(before, delta)
    Rope before(); Delta delta(); Rope after();
}

public record Delta(int lengthBefore, List<Replace> replacements) {
    public record Replace(int from, int to, Rope text) {}
    public enum Bias { BEFORE, AFTER }
    static Delta identity(int length);
    static Delta replace(int length, int from, int to, Rope text);
    static Delta diff(Rope before, Rope after);
    Rope apply(Rope text);
    Delta then(Delta next);
    Delta invert(Rope before);
    int map(int offset, Bias bias);
    int lengthAfter(); boolean isIdentity();
}
```

The program keeps `change.after()`. Consumers that work by edits (a language server, an incremental
parser, undo) read `change.delta()` and compute positions in `change.before()`. `Change.of` computes
`after` from the other two, so the three cannot disagree. A `Change` built any other way does not compile.

The new text alone would make every consumer diff two texts to find what changed, which is the O(n)
work this task removes. The delta alone would make the program apply it to the text it holds.
If the program has changed that text in the meantime (a reload from disk, replace all), the delta no longer
fits and the program fails or corrupts its text. With `after` in the message the program never applies
anything. It can compare `change.before()` with its own text by reference when it cares.

**Normal form.** The constructor sorts nothing. It rejects replacements that are out of order, overlap or
reach past `lengthBefore`. It drops empty ones (nothing deleted, nothing inserted) and merges ones that
touch. After that, two deltas that keep the same characters of the old text and put the same text between
them are equal as records. Associativity of `then` and `invert(invert(d)) == d` hold as equality, not only
as equal results. One delta can hold many replacements, so typing at five carets, or replace all, is
one delta and one undo step.

A public list of retain, delete and insert steps (Quill, ot.js) carries the same information. Replacements
read better and map one-to-one onto LSP's ranges. `then` uses retain, delete and insert steps inside the
class.

**Bias.** `map(offset, bias)` moves a caret, a selection end or a mark through an edit. Text inserted
exactly at the offset goes after it with `BEFORE` and before it with `AFTER`. An offset strictly inside a
replaced range goes to the start or the end of the new text by its bias. An offset at the start of a
replaced range goes to the start, and one at its end goes to the end. These are CodeMirror 6's rules.

## 3. Offsets, lines and LSP positions

Offsets count UTF-16 code units. `String`, `TextRange`, `Position.index`, `Highlighter.Token`,
`Graphemes` and `Lsp.Pos.character` already count them, and so do Skija's text APIs and LSP's default
position encoding. Counting code points would put a conversion at each of those boundaries. A rope may
hold any `char` sequence, like a `String`. Carets stay on grapheme boundaries because `TextEdit` and
`Graphemes` keep them there. The rope does not enforce it.

Lines break at `'\n'` only. `Disk.read` and `TextEdit.cleanLines` already turn `\r\n` and `\r` into
`\n`, and `Pad.Doc.eol` remembers what the file used. A `'\r'` in a rope is an ordinary character. A text
with `k` line breaks has `k + 1` lines. The offset of a line break belongs to the line it ends.

The line index is on `Rope`: `lineCount()`, `lineOf(offset)`, `lineStart(line)`, `lineEnd(line)`
(before the break) and `offsetOf(line, column)`. An LSP position `(line, character)` is exactly
`(lineOf(o), o - lineStart(lineOf(o)))`, with no conversion. `offsetOf` clamps as `Lsp.index` does. A
column past the line's end gives its end, a line past the last gives the end of the text. A server that
negotiates UTF-8 or UTF-32 positions (LSP 3.17 `positionEncoding`) needs a conversion inside one line
only, by slicing the line and counting. Display columns (tabs, wide characters) are not offsets. They stay in
`lotus.core.Lines` and go to the display map (1.7).

Lengths are `int`, so one text holds up to 2^31 − 1 UTF-16 units (2 GB of ASCII, 4 GB of memory).

## 4. The laws

Each is an `@Property` test, run 1000 times per build. All 30 passed with 20,000 tries each once.

| Law | Test |
|---|---|
| `of(s).toString().equals(s)`; `length` and `charAt` agree with the string | `RopeLawsTest.ofThenToStringGivesTheStringBack` |
| `concat` is associative, `empty()` is its identity, lengths add | `concatIsAssociative`, `emptyIsTheIdentityOfConcat`, `lengthIsAdditive` |
| `t.slice(0, k).concat(t.slice(k, n)).equals(t)`; `slice` is `substring` | `slicesConcatenateBackToTheWhole`, `sliceIsSubstring` |
| Equality is by content; `hashCode` is the string's, however the rope was built | `equalityIsByContentAndTheHashIsTheStrings` |
| `lineCount` is one more than the `'\n'` count; joining two texts joins one line | `lineCountIsOneMoreThanTheLineBreaks`, `lineCountsAddLessTheJoinedLine` |
| Lines tile the text between breaks; `lineOf(o)` is the line whose range holds `o` | `linesTileTheTextBetweenLineBreaks`, `lineOfIsTheLineWhoseRangeHoldsTheOffset` |
| `offsetOf(lineOf(o), o - lineStart(lineOf(o))) == o`, and `offsetOf` clamps | `offsetOfInvertsLineAndColumn`, `offsetOfClampsPastALineAndPastTheText` |
| Insert then delete, or replace then put the slice back, is identity | `insertThenDeleteIsIdentity`, `replacingAndPuttingTheSliceBackIsIdentity` |
| The constructor keeps normal form, and is idempotent | `DeltaLawsTest.theConstructorKeepsNormalForm` |
| `d.apply(t).length() == d.lengthAfter()` | `applyGivesTheLengthAfter` |
| `identity` changes nothing and is a unit of `then` on both sides | `identityChangesNothing`, `identityIsAUnitOfThen` |
| `a.then(b).apply(t) == b.apply(a.apply(t))`; `then` is associative | `thenAppliesOneAfterTheOther`, `thenIsAssociative` |
| `d.invert(t)` undoes `d`; inverting twice gives `d` | `invertUndoes`, `invertingTwiceGivesTheDeltaBack` |
| `a.then(b).invert(t) == b.invert(a.apply(t)).then(a.invert(t))` | `theInverseOfAThenBIsTheInverseOfBThenTheInverseOfA` |
| `map` is monotone per bias, `BEFORE <= AFTER`, within the new length; identity maps nothing | `mapIsMonotoneInRangeAndBeforeNeverPassesAfter`, `mapThroughIdentityStays` |
| A kept character mapped `AFTER` lands on itself | `aKeptCharacterMapsOntoItself` |
| Mapping through `a.then(b)` is mapping through `a` then `b`, for offsets outside the composed replacements | `mappingThroughThenIsMappingThroughEachOutsideTheirReplacements` |
| `diff(a, b).apply(a) == b`, with at most one replacement | `diffTurnsOneTextIntoTheOther` |
| `Change.of(t, d).after() == d.apply(t)` | `aChangeHoldsTheTextAfterItsDelta` |

The mapping law does not hold inside merged replacements. Take `"abc"`, delete `b`, then replace `a` with
`Z`. Composed, that is one replacement of `ab` by `Z`. Offset 1 maps to 1 through the two steps with
`BEFORE`, and to 0 through the composed delta. CodeMirror has the same gap. It does not matter for undo,
which never maps through a merged step, and the test covers every offset outside the merged ranges.

## 5. How later tasks build on it

**Undo by delta (1.3).** An undo step is `Step(Delta forward, Delta inverse, selections before, selections
after)`, with `inverse = forward.invert(before)`. Undo applies the inverse to the current rope and sends
`Change.of(current, inverse)`; redo does the same with the forward delta. Consecutive typing merges by
composition, with `forward = a.then(b)`, `inverse = b.invert(middle).then(a.invert(before))`. The inverse law
above guarantees the merged inverse is the one a single step would have had. A step's memory is the text it
touched, and an inverse slices its text out of the old rope, so undoing "select all, delete" on a 500 MB
file copies nothing. A text the program changed itself (reload, replace all) becomes a step through
`Delta.diff`.

Built (2026-12-03) as `lotus.core.History`, a value in each editor's `Interaction.Area`: steps hold the two
deltas and the selections before and after (an anchor and a caret each), typing within `History.JOIN` (one
second) of the last typing joins the latest step, and at most `History.LIMIT` (1,000) steps are kept. A
history whose next step no longer fits the text's length undoes nothing. Laws in `HistoryLawsTest`: undoing a
recorded edit gives the text and selection before it and redoing it those after; undoing every step of any
run gives the first text back, each through a state the run passed, and redoing them all the last.

**Several selections (1.5).** The runtime keeps a sorted list of selections, each an anchor and a head
offset. 1.5 must merge overlapping or touching selections first. Then typing builds one `Delta` with one
replacement per selection, and the constructor's ordering check guards the merge law. After any delta,
each selection's ends move by `map`: the caret that typed uses `AFTER`, so it lands after its own text.

Built (2026-12-03) as `lotus.core.Selections`, a value: ranges of anchor and head, sorted, neither
overlapping nor touching (the constructor refuses anything else; `Selections.of` makes the normal form), and a
primary. A joined selection points the way the primary does if it holds it, else the way the first of them
does. `replace` and `type` build one `Delta` with a replacement per selection and leave a caret after each;
`map` moves a caret with `AFTER` and keeps a selection's ends inside what it selected. Laws in
`SelectionsLawsTest`: the normal form is sorted, apart, idempotent and independent of the order given, and
covers what was covered; the primary holds the given primary; typing at every selection is typing at each,
last first; typing moves carets as mapping through its delta does; mapping through no change changes nothing.

**Multi-cursor (1.6).** Built (2026-12-03). `TextEdit` keeps one selection, the primary; the editor's runtime
state (`Interaction.Area`) holds the others beside it (`extra`), so every command written for one selection
stays as it was. The pure `lotus.core.Multi` runs such a command at each selection on the same text and joins
the changes into one `Delta` (one undo step): each result's change is found with `Multi.located`, which places
an ambiguous change (a character deleted from a run of the same character) by the caret after it, so two
carets in `aa` delete their own; a change that would overlap the one before it is left out, and two selections
on one line making the same change to it make it once. Keys in an editor: ⌘D (Ctrl+D) selects the word at the
caret, then each next place the selected text stands, wrapping around; ⇧⌘L (Ctrl+Shift+L) selects every place;
⌥⌘↑ ⌥⌘↓ (Ctrl+Alt+↑ ↓) add a caret above or below in the primary caret's column; Option-click adds a caret,
Shift-Option drag selects a column (`Multi.column`, display columns, short lines get a caret at their end);
Escape and a plain click leave the primary. Typing, pasting, moves (each caret keeps its own column on ↑ ↓),
deletions, Enter, Tab and Shift-Tab act at every selection; Copy joins the selected texts with line breaks and
a paste with as many lines as there are selections puts a line at each; undo, the line commands, Go to Bracket
and comments act on the primary alone, and an input method composes at the primary. Lotuspad lists the four
commands in its palette. Laws in `MultiLawsTest`: with one selection it is the edit itself;
typing at several is `Selections.type`; the selections after any edit are in normal form inside the text; a
located change turns the text before into the text after. `MultiCursorTest` drives the keys and the mouse.

**The display map (1.7).** The display map turns text lines into screen rows, for wrap and fold. It is a
pure function of the rope, the folds, the wrap width and the tab size. The delta gives the touched lines:
from `before.lineOf(r.from())` to `before.lineOf(r.to())` for each replacement, mapped into the new text.
Rows outside them are kept. The map is likely a second tree whose summaries include row counts and the
widest row, which also removes `Editors.maxX`'s scan of every line per frame. Nothing in `Rope` blocks
this. If 1.7 wants a generic sum tree, 1.2's tree can be extracted without changing a public type.

Built (2026-12-03) more simply, with wrap (1.8) and folding (1.9). `lotus.core.DisplayMap` is a value made from
the line index, the closed folds and the wrap width. With neither it is the identity: a row is a line and every
question is answered from the line index, so an editor that wraps and folds nothing pays nothing. Otherwise it
holds two arrays, each row's line and start, built in one pass over the shown lines (`DisplayMap.cached` keeps
the last eight by text instance, folds and width, since a frame asks many times); a tree that updates by delta
is left for when a file that wraps is too long for that pass. A line is cut after the last space that fits in
`wrap` display columns, or where the row is full when none does; a character is never split, and a caret where
a line is cut is on the row that begins there. A closed fold (`DisplayMap.Fold(header, last)`) keeps its header
as a row and hides the rest. The editor (`Editors`) works on rows: layout, scrolling, the gutter (a number on a
line's first row only), caret and selection rectangles, ↑ ↓ and Page Up/Down by rows, the point under the
pointer, guides, the gutter's diff bars and the minimap. Wrapping is `editor.wrap(true)` and takes the text
area's width (never under 8 columns); it turns sideways scrolling off. Laws in `DisplayMapLawsTest`: with no
folds and no wrap row `r` is line `r`; a shown line's rows put together are the line, a hidden line has none;
no row is wider than the wrap unless it holds one character; `rowOf` of a row's start is that row and rows go
down as offsets go up; an offset comes back from its row and column. A wrapped row starts at the text's left
edge, not at its line's indent.

**Folding (1.9).** Built (2026-12-03), by indentation: `lotus.core.Folds` (pure) says a line heads a fold when
the next line that is not blank is indented more, and the fold runs to the last line indented more before the
first that is not (trailing blank lines stay out). An editor folds when it asks (`editor.folding(true)`) and
shows line numbers: a chevron on each header, in a column of its own after the line numbers (faint while open and only while
the pointer is over the gutter, a right-pointing one, always shown, when closed) that a click toggles, a pill
with three dots after a closed header's text that a click opens, and keys: ⌥⌘[ ⌥⌘] (Ctrl+Alt+[
and ]) close or open the innermost fold at the caret, with Shift every fold. The closed folds are runtime state
in `Interaction.Area.folds`, never seen by the view; each edit, undo, redo and a text the program sets maps them
through its delta (`Folds.map`): a fold moves with its lines, and one whose hidden lines the edit touches opens.
A caret that lands in a hidden line (a selection, Go to Line, a search) opens the folds around it, and closing a
fold over the caret moves it to the header's end. Laws in `FoldsLawsTest`: every fold `all` gives is the one
`at` gives for its header and hides only deeper or blank lines; an edit above a fold moves it by the lines the
edit adds; an edit inside what a fold hides opens it. `WrapFoldTest` drives wrap and folds in the editor, `FoldColumnTest` the chevrons' column.
Lotuspad folds in every code editor; Settings' "Wrap lines" (`Prefs.wrap`, off by default) and Toggle Word
Wrap in the palette wrap them, and the palette lists Fold, Unfold, Fold All and Unfold All.

**Incremental LSP sync (5.5).** With `TextDocumentSyncKind.Incremental`, each `Change` becomes one
`didChange` with one content change per replacement, in descending order of `from`. Positions come from
`change.before()`: `(lineOf(from), from - lineStart(...))` to the same for `to`, and the text is
`r.text().toString()`. LSP applies content changes in order, so descending order keeps every earlier
position valid. There is one catch. `LanguagePort.change` drops an update older than one already sent, which is
right for whole texts and wrong for deltas. 5.5 must send every change in order per file, or fall back to
the whole text after a gap.

Built (2026-12-03) without that catch: `LspClients` keeps, per document, the rope the server last had, and
sends the difference between it and the new rope, not the editor's own changes. `Lsp.sync(before, after)`
finds the two ropes' common start and end (skipping the subtrees they share) and gives one edit in `before`'s
positions, read from the rope's line index (`Lsp.posInLines`; Lotuspad's documents end lines with `\n`
alone). A dropped late update leaves no gap, since the next difference is taken from what the server has. The
whole text is sent to a server that syncs fully, and when a byte order mark comes or goes (it is never sent).
`LanguagePort.change` takes the `Rope`. Laws in `LspSyncLawsTest`: the edit applied to the text before gives
the text after, and positions from the line index are the counted ones; `LspClientsTest` edits a file in
pyright by ranges and completes on the result.

**Incremental parsing (5.2).** A tree-sitter style parser wants each edit as start, old end and new end,
in bytes and as points. With UTF-16 input, bytes are twice our offsets, and points come from `lineOf` and
`lineStart` in `before` and `after`. The parser reads text through a callback, which `slice` serves (1.2
may add a chunk iterator to avoid small copies). The line highlighter we have now gets its first changed
line from the delta (`after.lineOf` of the first replacement's mapped start), which replaces
`Arrays.mismatch` over two copied arrays.

## 6. Migrating callers (task 1.4)

Done (2026-12-03). The steps below were the plan; how each landed follows the list. Each step built, kept
`mvn -q verify` green and was one commit (5 and 6 went in with 3 and 4).

1. **`Lines` reads a rope.** `Lines.of(Rope)` wraps the rope's line index without scanning. `Lines.of(String)`
   wraps `Rope.of(s)`. Display columns (`expand`, `expandedIndex`, `rawIndex`, `index`) do not change.
2. **`TextEdit` holds a `Rope`.** One implementation serves both single-line fields and editors. `Input`
   converts its `String` value at the edge, which costs nothing for a field's size. Each editing operation
   also builds the `Delta` it made, so step 4 has it without diffing. `Graphemes` takes `CharSequence` and
   reads a window around the offset. Existing `TextEdit` tests keep their strings through `Rope.of`.
3. **`Node.Editor` carries a rope.** Its components become `Rope text` and
   `Function<? super Change, ? extends M> onChange`, and `change(String)` becomes `change(Change)`. `Ui` gets
   `editor(Rope, Function<? super Change, ? extends M>)`. `editor(String, Function<? super String, ...>)`
   stays as an adapter (`Rope.of(text)`, and `c -> f.apply(c.after().toString())`), so `PadView` and
   `HarnessView` compile unchanged. Only `lotus.core` reads `ed.text()` today (`Interaction`, `TreeDump`).
4. **`Interaction` sends changes.** `areaEdited` sends `Change.of(before.text(), delta)`. "Did the text
   change" becomes `!delta.isIdentity()`. `refresh` adopts the program's rope. The same reference changes
   nothing. Otherwise `Delta.diff(old, new)` gives the undo step and maps the caret (today the caret jumps to
   the end; mapping it is a small behaviour change to call out in that commit). Undo still keeps `TextEdit`
   snapshots, which now share structure. 1.3 replaces them with deltas.
5. **`Editors` and the composition.** Each frame builds `Lines` from the rope once and slices only the
   visible lines. `TextEdit.shown()` with an IME composition is `text.replace(start, end, composed)`.
6. **`Highlights`.** The memo keeps the rope it highlighted. An identical rope means nothing changed.
   Otherwise the area records the lowest offset its deltas touched since the last frame and hands it over,
   instead of `Arrays.mismatch`.
7. **Lotuspad.** `Pad.Doc.text` and `saved` become `Rope`, and `Pad.Edit` carries a `Change`. Dirty is
   `!text.equals(saved)`; 1.2's equality stops early at shared nodes. Replace all builds one `Delta` from
   `Search.all`. `Search` works on `CharSequence`, which regular expressions accept. `Disk.read` returns a
   rope and `Disk.write` writes it chunk by chunk. `LanguagePort.change` keeps sending `toString()` until 5.5
   (done: it sends the changed range).
8. **Delete the adapter.** Move `HarnessView`'s two editors (the composer draft and the read-only result)
   to ropes and delete `editor(String, ...)`. No editor path takes a `String` after this.

**As built.** Steps 1 to 7 landed as planned, with these differences. `Delta.diff` finds the common ends with
`Rope.commonPrefix` and `commonSuffix`, which skip subtrees the two ropes share, so diffing a version against
its edit costs the depth of the tree and the changed chunks, not the length (law: the ends found are the
strings' own). `Highlights` gets its first changed line the same way, not from a recorded offset. In
Lotuspad, the records that carry a document's text (blame, prediction, formatting, rename, symbols, the
gutter's base) hold the `Rope`, and the pure functions that read it (`Lsp` positions, `Search`,
`SelectedLines`, `GoToLine`, `Predict.wanted`) take `CharSequence`; `Chars` finds a line break through the
rope's line index. A `String` is made only at the edges: the language server (until 5.5, now done), the disk (until
1.14), git's line diff, and prompts. `Changes.edit` finds the changed lines from the ropes' common ends.

**Step 8, changed.** `editor(String, ...)` stays, as the adapter for short texts: the composer's draft and
the read-only results in the conversation, a few hundred characters, where a `String` costs nothing and keeps
those views simple. Documents never go through it. Deleting it would buy nothing measurable.

1.14 (done, 2026-12-03) removed `Disk.MAX_BYTES`. `Disk.read` decodes a text as it reads it, through an
`InputStreamReader` with a reporting decoder and `Disk.LineEnds` (which turns `\r\n` and `\r` into `\n`
and notes CRLF and NUL as it goes), straight into `Rope.read`; a file above the picture limit is never held
as one array of bytes either, and a file that is not UTF-8 is read again in the fallback. `Disk.write` and
`Disk.encode` take a `CharSequence` and encode 64K slices (never between the halves of a surrogate pair),
checking first that the charset holds every character, so nothing is written when one does not. The only
limit left is memory: a file over a quarter of the heap Java may use is refused, saying so.
`Indent.detect` reads the first 10,000 lines. Law: reading through `LineEnds` in pieces of any size gives
what replacing the line ends in the whole string gives (`DiskLargeTest`, which also opens and writes back a
17 MB file byte for byte).

What stays source compatible through all of 1.4: `TextRange`, `Position`, `Selection`, `Squiggle`,
`Highlighter` and `Indent` keep their types and meaning, because offsets stay UTF-16. Find results,
squiggles and LSP positions computed today point at the same characters afterwards. What breaks, on
purpose: `Node.Editor`'s `text()`, `onChange()` and `change(...)` types (read only inside `lotus.core`), and
the payload of `Pad.Edit` and `Harness.Draft`.

## 7. The tree as built (task 1.2)

`Rope` holds a `RopeTree.Node` (package-private) and the `RopeTree` shape that made it. Both are immutable,
every field is final and computed at construction (there is no lazily cached hash), so any thread may read
any version.

**Shape.** A B-tree: leaves are `String` chunks of 512 to 2048 UTF-16 units, branches have 8 to 16 children,
all leaves are at one depth, and the root alone may be smaller (a lone leaf, or two children). A node caches
its length, its `'\n'` count and its `String.hashCode` plus 31^length (which lets a parent combine the hash of
its children without reading text). A branch also keeps the running length and line totals of its children,
so a lookup walks one child scan per level. The constants are `RopeTree.MIN_LEAF`, `MAX_LEAF`,
`MIN_CHILDREN`, `MAX_CHILDREN`. The root of a 1 MB text has height 3 (four levels with the leaves), of 16 MB height 4, of 100 MB height 5.

**Where a chunk may not end.** Between a high and a low surrogate. The builder cuts one unit early, a merge
of two chunks moves its cut by one, and `concat` re-cuts the two edge chunks around a seam that would split a
pair. `RopeTree.check` (called by the tests after every step) enforces it, with the size bounds, the
depths, and every cached summary against its recomputation.

**Operations.** `slice` cuts the two edge leaves and shares every subtree between them. `join` goes down the
spine of the taller tree to the height of the shorter one and merges there. `replace` is two slices and two
joins. An edit builds 9 to 14 nodes and copies about one chunk (1,537 units for one inserted character), at
1 MB and at 100 MB alike. `equals` returns at once when lengths, line counts or hashes
differ; otherwise it walks both trees in step and skips any subtree that is the same object on both sides, so
a version and its undo compare in time proportional to what changed (0.5 microseconds at 100 MB), and two
unrelated equal texts in O(n).

**Building.** `Rope.builder()` (`append(CharSequence)`, `append(Reader)`, `build()`) cuts chunks of 1536 units
as pieces arrive and builds the tree from the bottom, in O(n) with one copy of each unit. `Rope.read(Reader)`
is the same for one reader. Nothing holds the whole text as a string. Offsets stay `int`: a tree whose length
would pass 2^31 − 1 throws `ArithmeticException`.

**Choosing the constants.** `RopeBench shapes` on a 16 MB text (best of five 0.3 s rounds, same machine as
below):

| Chunk, children | Insert | `lineOf` | Nodes | Nodes built per edit | Height |
|---|---|---|---|---|---|
| 128..512, 4..8 | 315 ns | 117 ns | 49,941 | 17 | 6 |
| 256..1024, 8..16 | 511 ns | 140 ns | 23,308 | 11 | 4 |
| 512..2048, 4..8 | 414 ns | 204 ns | 12,491 | 15 | 5 |
| **512..2048, 8..16** | 416 ns | 244 ns | 11,657 | 12 | 4 |
| 512..2048, 16..32 | 627 ns | 212 ns | 11,280 | 9 | 3 |
| 1024..4096, 8..16 | 677 ns | 336 ns | 5,832 | 11 | 4 |
| 2048..8192, 8..16 | 933 ns | 598 ns | 2,917 | 9 | 3 |

Smaller chunks double the nodes without a faster edit, larger ones slow an edit and a line lookup (both
scan a chunk), and 16 to 32 children copy more per level. The design's first guess was the knee.

**Numbers.** Apple M4 Pro, 14 cores, 48 GB, macOS, OpenJDK 25.0.5.1 (default heap, 12 GB). Run
`java -cp lotus-api/target/classes:lotus-api/target/test-classes:lotus-motion/target/classes lotus.api.RopeBench [1 16 100 shapes]`
after `mvn -q -pl lotus-api test-compile`. It is a main method, not a test, so `mvn verify` never runs it. The
tests assert on node and character counts only (`RopeBenchTest`, `RopeTreeTest`), never on time. Text is
generated lines of 20 to 90 characters. The reference is `StringRope`, task 1.1's class. Its "build" only
scans for line starts, because it is handed a `String` already.

| | 1 MB tree | 1 MB ref | 16 MB tree | 16 MB ref | 100 MB tree | 100 MB ref |
|---|---|---|---|---|---|---|
| Build from a `String` | 275 µs | 326 µs | 4.8 ms | 6.0 ms | 31.6 ms | 38.4 ms |
| Build from a `Reader` | 290 µs | | 5.5 ms | | 35.0 ms | |
| Insert one character, middle | 450 ns | 872 µs | 403 ns | 16.2 ms | 365 ns | 101 ms |
| Delete one character, middle | 1.07 µs | 735 µs | 1.10 µs | 13.0 ms | 1.18 µs | 82 ms |
| `lineOf(offset)` | 163 ns | 41 ns | 224 ns | 52 ns | 381 ns | 68 ns |
| `lineStart(line)` | 144 ns | 11 ns | 238 ns | 12 ns | 277 ns | 11 ns |
| `charAt` | 31 ns | 11 ns | 44 ns | 11 ns | 55 ns | 11 ns |
| Slice 50 lines (a screenful) | 1.29 µs | 1.12 µs | 1.74 µs | 1.34 µs | 1.60 µs | 1.35 µs |
| `equals`, version vs its edit | 316 ns | 34 µs | 437 ns | 577 µs | 517 ns | 3.6 ms |
| `equals`, equal, nothing shared | 57 µs | 35 µs | 1.2 ms | 573 µs | 5.1 ms | 3.5 ms |

An edit costs the same at every size and the reference's grows with the text: that is the point. Reads cost
more than the reference's flat array and `String` (3 to 25 times, still under 400 ns), which is the
price of the tree, and a screenful slice is 15 to 30 percent slower. Comparing two equal texts that share
nothing is up to 2 times slower than `String.equals`.

## Open questions

1. **Loading huge files.** Answered by 1.2: `Rope.read(Reader)` and `Rope.builder()` cut chunks as they
   arrive, and since 1.14 `Disk.read` decodes into them instead of one `String`.
2. **`commonPrefix`.** `Delta.diff` and the `Highlights` memo both need the length of the common start of
   two ropes. On a tree it is O(log n) when the ropes share nodes. 1.2 could add `Rope.commonPrefix(Rope)`
   as one more law-tested method.
3. **Rebasing a delta over another.** A language server's formatting edits or an agent's edit computed
   against version N can arrive after the user typed. Mapping each replacement's ends through the user's
   delta handles it. A `Delta.rebase(Delta over)` with OT's convergence law would make it a tested
   operation. Not needed before 5.x.
4. **Code points.** Nothing needs a code point count now. If a server only speaks UTF-32 positions, a
   per-chunk code point summary keeps conversion O(log n).
5. **`CLAUDE.md`'s Decisions list** should get a "Text model" line when this branch merges. This branch
   leaves `CLAUDE.md` alone to avoid conflicts with sibling branches.
