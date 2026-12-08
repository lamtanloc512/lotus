# 63. Editor toolbar

> Vietnamese reader copy: [0063-editor-toolbar.vi.md](0063-editor-toolbar.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** An editor showed its text under the tab strip and nothing else. Where the file sits in the project, which symbol the caret is in, and the editor's own switches (inlay hints, the minimap, blame) were reached only through the Settings dialog, the palette or the outline page.

## Decision

Each editor, focused pane or not, has a bar above its text (`Toolbar`), on the editor's page colour, with Zed's two parts:

- **Breadcrumbs.** The project folder's name and the file's path in it (`Toolbar.place`; a file outside the project shows its whole path), cut at the start when the bar is narrow, then the symbols the caret is in, outermost first, each in its kind's colour (`Outline.path`: the symbol `Outline.current` picks and the symbols that hold it). A press opens Go to Symbol in File; a right-click copies the relative path. The outline is the one the outline page reads: `Outline.follow` now asks the server while the page or the breadcrumbs show, and only then.
- **Quick actions.** Open Preview to the Side, for a Markdown file (`MdPreview.Open`; the title bar no longer has it), Find (lit while the find bar is open, a second press closes it), Inline Assist (for a file on disk), the **Selection** menu (`Menus.Selection`) and **Editor Controls** (`Menus.Controls`). The Selection menu lists registered commands in Zed's groups: Select All, Select Next Occurrence, Select All Occurrences, Select Line, Add Cursor Above and Below; Add to Agent Thread; Go to Symbol, Go to Line/Column; Next and Previous Problem; Next and Previous Hunk; Move Line Up and Down, Duplicate Selection. Each row is built from the registry (`Menus.registered`): a `Send` command's message, disabled when it sends nothing in this state, or a `Press` command's key pressed for the focused editor, which a button press leaves focused; keys as `PadCommands.keyLabel` writes them. Editor Controls lists settings, each checked when on, and a press sets it the other way through `Settings.Set`, so the menu, the Settings page and `settings.json` agree: Inlay Hints, Semantic Highlights, Minimap, Edit Predictions; Diagnostics (off or all) and Inline Diagnostics (disabled while diagnostics are off); Line Numbers, Selection Menu, Auto Signature Help; Inline Git Blame.

Zed's rows for what Lotuspad does not have (Expand and Shrink Selection, Code Lens, Column Git Blame, Diff Against Default Branch, Vim and Helix modes) are left out rather than shown disabled: no setting or command stands behind them yet.

Three settings with Zed's keys, on the Editor page's Toolbar group, all on by default: `toolbar.breadcrumbs`, `toolbar.quick_actions`, `toolbar.selections_menu`. With both parts off the bar is an empty row, so the editor below keeps its place in the tree, its caret and its focus. A pane that is not focused sends what its bar sends through `Panes.In`, so a press focuses that pane first.

Laws in `OutlineLawsTest` (the caret's path ends at its symbol, starts at the top, goes down one level at a time and keeps the outline's order); headless in `ToolbarTest`; pictures from `OutlineShots`.

Pressable segments (2026-12-08): the breadcrumbs are now segments pressed one by one, a folder listing its entries and the file's name or a symbol listing the file's symbols; see [0091](0091-clickable-breadcrumbs.md).
