# 90. Show Usages

> Vietnamese reader copy: [0090-show-usages.vi.md](0090-show-usages.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Find References ([0038](0038-references.md)) always opens a results tab, which takes a pane for a question often answered at a glance. The owner asked for a popup of the uses at the caret, as JetBrains' Show Usages gives.

## Decision

**Show Usages** (`code.usages`, ⌥⌘F7 on macOS, Ctrl+Alt+F7 elsewhere; in the editor's right-click menu under Find References and in the palette) asks the server the same `textDocument/references` question as Find References and shows the answer as a **popup at the caret** whatever its size. It is the choice popup of [0038](0038-references.md) in a second mode, not a new kind of popup: `References.Found` carries `References.Where` (`TAB`, `CHOICE` for a short choice of definitions, `USAGES`) instead of a flag, and `References.Choice` carries `usages`, the question's document (`origin`) and the server's count (`found`), so the popup's places can become the results tab with no second request (`Choice.loaded`, `References.ChoiceTab`).

- **Header:** `Usages of EzyPacket (28)`: the symbol in the code font, the server's count; when the list is cut, `Showing 100, 37 more`; a button (`Open in Find Window ⌥⌘F7`) opens the results tab, as does the key pressed again while the popup has the keyboard (a capture of the filter field).
- **Rows:** a filter field with the keyboard (every word in the path or the line, as the choice popup filters), then the places grouped by file in the results tab's order (`References.group`: the file asked from first, code before tests, then by path): a row per file (its icon, its name, its folder dimmed and cut at the start, its count), then a row per place (the line number, the line without its indentation, the symbol's text marked on the info colour in the code font). ↑ ↓ move (wrapping), Enter or a click goes there through `Code.GoTo` (so Go Back returns), Escape closes; the chosen row is revealed as the list scrolls.
- **Bound:** at most `References.USAGES_MAX` (100) places are drawn, after the filter; `References.bounded(rows, max)` cuts a list into runs of one file each and counts the rest. A line is cut at the place by `References.marked`: at most 48 characters before it, behind an ellipsis.

Laws in `ReferencesLawsTest`: the bounded groups hold the first `min(n, max)` rows in order and the kept and the left out make `n`; neighbouring groups are of different files, and rows grouped by `References.group` give each file one group; the usages popup draws at most its bound and its chosen row is one it draws; a marked line's three parts are the stripped line, the name the span's text. Headless in `UsagesTest` (a popup, not a tab; files grouped, the current first; the arrows and Enter open the place selected; Escape; the key again and the header open the tab with one request; more than 100 uses show 100 and say how many more; the menu and the palette). Pictures from `NavigationShots`.
