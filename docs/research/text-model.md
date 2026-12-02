# The editor's text model

> Vietnamese reader copy: [text-model.vi.md](text-model.vi.md).

Task 1.1 of the Lotuspad plan (epic E1): choose the structure behind an editor's text, decide what
`onChange` carries, and write the laws. December 2026. The types are in `lotus.api` (`Rope`, `Delta`,
`Change`) and their laws are property tests (`RopeLawsTest`, `DeltaLawsTest`). This task moves no caller.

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
   versions. The class in this branch is a String-backed reference. Task 1.2 puts the tree inside it.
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

The tree is not built in this task. `Rope` here keeps one `String` and an `int[]` of line starts, so it
is O(n) per edit. It is the **reference implementation**, not the final structure. Task 1.2 replaces the
inside of the class and keeps its public methods, the target complexities written on each method, and
`RopeLawsTest` and `DeltaLawsTest` unchanged. The chunk size is a 1.2 choice. It should never end a chunk
between the two halves of a surrogate pair, so a per-chunk count of code points stays exact if one is
added.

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

**Several selections (1.5).** The runtime keeps a sorted list of selections, each an anchor and a head
offset. 1.5 must merge overlapping or touching selections first. Then typing builds one `Delta` with one
replacement per selection, and the constructor's ordering check guards the merge law. After any delta,
each selection's ends move by `map`: the caret that typed uses `AFTER`, so it lands after its own text.

**The display map (1.7).** The display map turns text lines into screen rows, for wrap and fold. It is a
pure function of the rope, the folds, the wrap width and the tab size. The delta gives the touched lines:
from `before.lineOf(r.from())` to `before.lineOf(r.to())` for each replacement, mapped into the new text.
Rows outside them are kept. The map is likely a second tree whose summaries include row counts and the
widest row, which also removes `Editors.maxX`'s scan of every line per frame. Nothing in `Rope` blocks
this. If 1.7 wants a generic sum tree, 1.2's tree can be extracted without changing a public type.

**Incremental LSP sync (5.5).** With `TextDocumentSyncKind.Incremental`, each `Change` becomes one
`didChange` with one content change per replacement, in descending order of `from`. Positions come from
`change.before()`: `(lineOf(from), from - lineStart(...))` to the same for `to`, and the text is
`r.text().toString()`. LSP applies content changes in order, so descending order keeps every earlier
position valid. There is one catch. `LanguagePort.change` drops an update older than one already sent, which is
right for whole texts and wrong for deltas. 5.5 must send every change in order per file, or fall back to
the whole text after a gap.

**Incremental parsing (5.2).** A tree-sitter style parser wants each edit as start, old end and new end,
in bytes and as points. With UTF-16 input, bytes are twice our offsets, and points come from `lineOf` and
`lineStart` in `before` and `after`. The parser reads text through a callback, which `slice` serves (1.2
may add a chunk iterator to avoid small copies). The line highlighter we have now gets its first changed
line from the delta (`after.lineOf` of the first replacement's mapped start), which replaces
`Arrays.mismatch` over two copied arrays.

## 6. Migrating callers (task 1.4)

Plan only. This task moves nothing. Each step builds, keeps `mvn -q verify` green and is one commit.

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
   rope and `Disk.write` writes it chunk by chunk. `LanguagePort.change` keeps sending `toString()` until 5.5.
8. **Delete the adapter.** Move `HarnessView`'s two editors (the composer draft and the read-only result)
   to ropes and delete `editor(String, ...)`. No editor path takes a `String` after this.

1.14 then removes `Disk.MAX_BYTES` once `Disk.read` can decode into chunks without one large `String`
(see the open questions).

What stays source compatible through all of 1.4: `TextRange`, `Position`, `Selection`, `Squiggle`,
`Highlighter` and `Indent` keep their types and meaning, because offsets stay UTF-16. Find results,
squiggles and LSP positions computed today point at the same characters afterwards. What breaks, on
purpose: `Node.Editor`'s `text()`, `onChange()` and `change(...)` types (read only inside `lotus.core`), and
the payload of `Pad.Edit` and `Harness.Draft`.

## Open questions

1. **Loading huge files.** `Rope.of` takes a `CharSequence`, so loading a file still builds one `String`
   first. 1.2 or 1.14 should add a builder that appends decoded chunks (for example `Rope.read(Reader)`).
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
