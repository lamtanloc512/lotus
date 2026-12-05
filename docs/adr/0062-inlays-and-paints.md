# 62. Inlays and paints

> Vietnamese reader copy: [0062-inlays-and-paints.vi.md](0062-inlays-and-paints.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** Plan tasks 5.9 and 5.10. Code editors show what a language server knows but the code does not say: a parameter's name before an argument, an inferred type after a name (inlay hints), and names coloured by what they are, a parameter, a field, a type (semantic tokens). Before this, an editor drew its text in its highlighter's colours, with ghosts after the caret (`Ghost`) and notes at line ends. Nothing could stand inside a line, and nothing but the highlighter could colour a range.

## Decision

Two values in `lotus.api`, on the editor: `editor.inlays(List<Inlay>)` and `editor.paints(Paints)`. In Lotuspad, `Decor` asks the language servers for both and hands them to the editor that has the focus.

### Inlays

`Inlay(at, text, look, left, right)` is text drawn inside a line that is not part of its text.

- **Placement.** It is drawn before the character at `at`. A caret at `at` is drawn before it, so the inlay always sits just after the caret. Text after it moves right. `left` and `right` keep a space free on that side, outside its pill.
- **No index.** The caret steps over an inlay, a press on it lands at `at`, and a selection and a copy are of the text alone. Every point inside an inlay, or at either side of it, maps back to `at`.
- **Wrap.** Wrapping counts its width, with the character after it. Tab stops do not move.
- **Look.** Its look's colour, weight and slant draw its text. Its background is a pill behind the text (`EditorView.pills`, drawn by `Painter` before the rows).
- **Where it shows nothing.** An index past the text shows nothing. Nor is an inlay shown on a row longer than `LONG_ROW` (1,000 characters), on a line while an input method composes, or in the minimap.

`DisplayMap` keeps the inlays and counts their columns when it cuts rows (`cuts(s, wrap, inlays)`). Its cache key includes them, compared by identity first. `Editors.Segment` splices the inlay text into the row it shapes. `at` and `offset` map between text and row positions; `plain` gives the row without inlays.

Laws (`InlayLawsTest`):

- no row is wider than the wrap with its inlays, unless it holds one character;
- a line's rows are the line;
- `at` is strictly increasing and `offset(at(i)) == i`;
- a position inside an inlay goes back to its index;
- the plain row equals the row of the map without inlays, and the shown row is as long as the plain row plus the inlays' columns.

`InlayEditorTest` checks a press, the arrows, typing and the caret's place against a monospace measurer.

### Paints

`Paints` is a sorted set of styled ranges that do not overlap, laid over the highlighter's colours. Where a paint lies, what its style sets wins, and the highlighter's style fills in what it leaves unset (`Style.combine`).

- `Paints.of` sorts the ranges, drops empty ones, and cuts each overlap to the part after the range before it.
- `between(from, to)` finds a row's paints by halving. An editor gets the same instance each frame.
- `Runs.over(base, top, combine)` lays one row's runs over another's. Inlay runs are laid last and replace what is under them.

Laws: `PaintsLawsTest` (sorted, apart, not empty; every painted index came from a range; `between` gives exactly the paints that reach in), and `RunsLawsTest` (the style at every index; sorted and apart; no top gives the base back as it was).

### Lotuspad: `Decor`

**Asking.** `LanguagePort.inlayHints(file, span)` and `semanticTokens(file)` are new questions. `LspClients` declares both in its capabilities:

- inlay hints;
- full semantic tokens with the protocol's standard types and modifiers (`Decor.TYPES`, `Decor.MODIFIERS`), in the relative format, not overlapping, one line each.

It asks a server only when the server offers the feature. It reads tokens with the server's own legend, through the pure `Lsp.tokens`, which is the inverse of `Lsp.encodeTokens` (`LspTokensLawsTest`). A hint's label parts are joined onto one line (`LspClients.hint`). Both questions are `LspPolicy.Kind` values of their own, `HINTS` and `TOKENS`.

**Following the editor.** `Decor.follow` runs after each message, as `Outline.follow` does. When the focused document's answers are not for its text and nothing is asked for it, it asks once the text rests (`REST`, 300 ms). Both questions go in one command. A server still starting that answers with nothing is asked again after `RETRY`.

**Carrying answers through edits.** The answers are stored as indices in the text they were placed in (`Decor.Entry`). Until a new answer comes, they are carried through each edit (`Entry.moved`): a hint or mark that touches what the edit replaced is dropped, and what follows it moves with the text. So hints do not blink as the user types.

Laws (`DecorLawsTest`):

- placed marks are sorted, apart and each on one line;
- whatever an edit keeps stands before the same character, or over the same characters, as before;
- a text that did not change keeps everything.

**Drawing.** `Decor.drawn` makes the inlays and paints once per entry and look, and keeps the last one, so each frame gets the same instances.

- **Hints.** A hint is drawn in the text's colour at 60 % on a pill of 7 %.
- **Token colours.** A token's type and modifiers name a TextMate scope (`Decor.scope`): `parameter` is `variable.parameter`, `method` is `entity.name.function.member`, a `readonly` `variable` is `variable.other.constant`, and so on. The syntax theme gives that scope's style. A scope the theme does not colour paints nothing.
- **Left to the highlighter.** Keywords, comments, strings, numbers and operators get no scope, so the highlighter's colours stay.

**Settings**, on the language servers page, all on by default:

- `inlay_hints.enabled`;
- `inlay_hints.show_type_hints`;
- `inlay_hints.show_parameter_hints`;
- `inlay_hints.show_other_hints`;
- `semantic_tokens.enabled`.

**Tests.** `DecorTest` drives a headless Lotuspad with a scripted server. `RustAnalyzerDecorTest` checks the real rust-analyzer when it is installed: parameter and type hints, then its tokens placed as `entity.name.function` and `variable.parameter`.

## Measurements

Medians on a CPU, two runs each, before and after, with `FrameBench` on a 2 MB file of 45,296 lines and with `LongBench frames` at 2,000 items:

| Per frame | Before | After |
|---|---|---|
| Typing, no answers | 12.7, 13.3 ms | 18.4\*, 13.4 ms |
| Scrolling, no answers | 8.4, 12.2 ms | 11.8, 8.3 ms |
| Typing, an answer on every line | n/a | 22.3, 19.3 ms (update 1.6, 1.5; view 6.0, 5.2) |
| Scrolling, an answer on every line | n/a | 9.3, 9.3 ms |
| Transcript view, 2,000 items | 3.59 ms | 3.29 ms |
| Transcript refresh, 2,000 items | 0.46 ms | 0.48 ms |

\* Noise: that run's paint alone took 4 ms more, and nothing changed in the painter's path without inlays. The transcript's allocation per call is the same.

With answers on every line (`FrameBench decorated`: 45,297 hints and 63,415 marks), a key costs about 6 ms more. The answers are carried through the edit, and the inlays and paints are made again for the whole document. That cost grows with the number of answers in the file, not with the session; scrolling costs nothing more.

## What it does not do yet

- **Moving up and down.** The goal column ignores inlays, so the caret lands slightly off on a row with inlays.
- **Line ends.** A selection stops before inlays at a line's end.
- **The minimap** draws neither inlays nor paints.
- **Rows that show none.** Inlays are not drawn on rows longer than 1,000 characters, or while an input method composes.
- **What is asked.** Hints are asked for the whole document, not the visible range. Tokens are asked in full, never as a delta or a range.
- **The whole document per key.** Each key carries and redraws every answer in the file, about 6 ms at 45,000 hints. Only the visible lines' answers need to be made.
- **What servers send.** A server's `workspace/inlayHint/refresh` and `workspace/semanticTokens/refresh` are ignored: the next edit asks again. A hint's tooltip, its parts' links and its text edits are not used.
- **Other panes.** Only the focused pane's editor gets them.
