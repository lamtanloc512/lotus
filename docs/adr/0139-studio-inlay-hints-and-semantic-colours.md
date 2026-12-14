# 139. Lotus Studio shows a server's inlay hints and semantic colours

> Vietnamese reader copy: [0139-studio-inlay-hints-and-semantic-colours.vi.md](0139-studio-inlay-hints-and-semantic-colours.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** Studio's port and `LspClients` already asked for `textDocument/inlayHint` and
  `textDocument/semanticTokens/full`, and the Settings page listed `inlay_hints.*` and
  `semantic_tokens.enabled`, but nothing asked or drew them: the editor showed neither parameter
  names nor the server's colours, as Lotuspad does.

## Decision

**One value per open file, carried through edits.** `domain.lsp.Decorations` keeps, per file, the
text its answers are placed in, whether they were made for it, the text a question waits for, the
hints by index and the classed names (`Mark`: a range and a TextMate scope) sorted and apart, on
`LspState.decorations`. `Decorations.placed` places an answer in its text (hints past it dropped,
tokens of a type the highlighter colours itself dropped, marks cut to their line);
`Decorations.scope` maps a token type and its modifiers to a scope; `Entry.moved` carries the
answers over an edit: what the edit touched is dropped, what follows moves with the text. Folding
ranges stay in `Structure` (ADR 0120).

**Asked as the folding ranges are.** The `DecorFollows` reaction (priority 9165, after
`StructureFollows`) carries the shown file's entry to its text after every message and, when it is
not for it and nothing is asked for it, sends `DecorMessage.Due` once the text rests 300 ms.
`DecorHandler` asks both questions in one `AskDecor`, each only while its setting is on, performed
by `infrastructure.lsp.DecorAsker`. An answer for a text no longer asked
about is dropped; an empty answer from a server still loading is asked again after 2 s; a failed
question keeps the last answers. With `inlay_hints.enabled` and `semantic_tokens.enabled` both off,
or for a file no server serves, nothing is asked.

**Hints for the lines in view; tokens for the whole text.** Inlay hints are asked only for
`Decorations.window(top, text)`: the editor's top line (`Workbench.views`, as its `onView` says),
the 120 lines the tallest editor shows below it (`SCREEN`) and 100 lines either side (`MARGIN`).
The entry keeps the lines it asked (`Entry.lines`). When the editor scrolls so that what it shows
leaves them (`Entry.covers`), `DecorFollows` sends `Due` with the new top; `DecorHandler` asks only
when the top is the one the `Due` carries, else waits another 300 ms, so a scroll is asked about
once it rests. Such a question asks only the hints of the new lines; the semantic tokens, asked of
the whole text (Studio does not declare `semanticTokens/range`), are kept. The answer replaces the
hints: an entry holds only those of its asked lines, so carrying and drawing stay bounded by the
window, not the file. A failed question takes its lines as asked, so it is not asked again until the
editor scrolls past them.

**A server's refresh asks again.** The client declares `workspace.inlayHint.refreshSupport` and
`workspace.semanticTokens.refreshSupport`. `LspClients` turns `workspace/inlayHint/refresh` and
`workspace/semanticTokens/refresh` into `Lsp.Refresh`, fired into the `Inbox` by `ServerReports`
as the other reports; `LspRules.event` makes every entry stale (`Decorations.stale`: not fresh,
asking nothing, its answers kept and still drawn), and `DecorFollows` asks the shown file's again
once it rests; another file is asked when it is shown.

**Drawn once per answer and look.** `ui.lsp.DecorView` hands the editor `inlays` (the kinds
`inlay_hints.show_type_hints`, `show_parameter_hints` and `show_other_hints` allow, in the code's
ink at 60 % on a 7 % pill) and `paints` (each mark in `SyntaxTheme.style(root, scope)`, a scope the
theme does not colour left out), only for answers of the shown text. It remembers what it drew per
file (at most 16), keyed on the entry's identity, the flags, the root scope, the ink and the syntax
theme, so every frame and every pane gets the same instances and nothing is done per frame.

## Consequences

- The Settings page's inlay hint and semantic colour switches now apply, at once.
- Measured with `StudioBench#decoratedEditorSteps` (3,000 lines, 2,000 hints, 1,500 names, warm
  pair): a caret move costs the same with and without them (about 904 KB a step either way) and so
  does a hover; a typed character allocates about 1.2 MB more (2.8 MB against 1.6 MB), of which
  Studio's carrying and redrawing are about 375 KB and 0.23 ms, the rest the core laying out the
  new inlays.
- Inlay hints are asked for the lines around the editor's top, at most 320 lines, so a very long
  file costs an answer the size of the window per rest; scrolling far asks again (hints only).
  Closed folds are not counted: below a large closed fold the editor shows lines past the window
  until the next ask. `StudioBench` before and after: caret, typing and hover steps in the decorated
  3,000-line file allocate the same per step (913 KB, 2.82 MB, 39 KB).
- Laws: `DecorationsLawsTest` (placed hints and marks sorted and inside the text, marks on one
  line; what an edit keeps stays on the same characters; an unchanged text keeps them; both
  switches off ask nothing; the window covers what the editor shows inside the text; a stale entry
  keeps its answers and asks nothing), `DecorHandlerTest` (asked once the text rests, one request
  per switch on, stale answers dropped, a loading server asked again, a failure keeps the answers;
  a long file asked only around its top, a scroll within the asked lines asks nothing and past them
  asks the hints only once it rests, the tokens kept; a server's refresh asks again),
  `DecorViewLawsTest` (switches off draw nothing, same entry gives the same instances), and the
  headless `StudioDecorTest`.
- A token over a word the file's highlighter colours as a keyword is left out
  (`Languages.keywords`, `Decorations.placed` with them): `var`, which a Java server colours as the
  type it stands for, keeps the keyword's colour whether the server's answer reaches its line yet or
  not, so it no longer changes colour while a line is edited.
