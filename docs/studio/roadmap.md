# Lotus Studio: moving Lotuspad over

> Vietnamese reader copy: [roadmap.vi.md](roadmap.vi.md). Keep both in sync in the same commit.

Lotus Studio (ADR 0110) takes Lotuspad's features one at a time, in the order below. A step lists the `lotus-pad`
files it copies from and how messages from outside come in, when they do (the `Inbox`, through CDI events). Each step
ends with its handler's tests, an end-to-end `@QuarkusTest`, PNGs looked at, and this list updated.

A library that `lotus-pad` keeps in a subpackage (`syntax`, `text`, `markdown`, `lsp`, …) is copied when the first
step needs it, into the layer its code belongs to: pure parsing and rules into `domain`, I/O into `infrastructure`.
They are not shared as a module yet: `text` reads `lsp`, which reads `lotus.agent`, so sharing one would bring the
agent with it.

## Done

| Step | What | From `lotus-pad` |
|---|---|---|
| 1 | Select Color Theme: bundled looks, Follow system, VS Code theme files | `ThemePicker`, `Themes` |
| 2 | Folder panel: ⌘O, a tree that follows the disk, the last folder opened again | `Tree` (plain folders), `FolderWatcher`, `Lotuspad.chooseFolder` |
| 3 | Editor: tabs, editing, ⌘S, ⌘W asking before unsaved edits are lost, line breaks kept | `Pad.Tab`, `Saves`, `Unsaved`, `files/Disk` (UTF-8 only) |
| 4 | Syntax colours: a tab's language from its file name, colours from the worn look (bundled or an imported VS Code theme), pairs, comments and indent; another theme recolours open files | `syntax/` (`Languages`, `LanguageCatalog`, in `domain.syntax`), `PadView.editor`, `EditorLook` (colours only; the settings are step 11) |
| 7 | Key map with chords (⌘K ⌘T) and the user's `keymap` file, command palette ⇧⌘P | `commands/`, `PadCommands`, `UserKeys`, `Palette` |
| 8 | Go to File ⌘P: the open folder's files by fuzzy match, best first, letters marked, files shown lately first; the index walked once per change on disk (at most 20,000 files, build output and hidden files left out), typing narrows the last matches | `QuickOpen`, `files/Globs`, `Disk.index`, `Search.files` |
| 5 | Status bar (caret, selection, language, encoding, line breaks, indent, the notice); a file opens at its top; files read in UTF-16 by its mark, UTF-8, else Windows 1252, saved in the charset they were read in (refused, naming the character, when one does not fit); Reopen and Save with Encoding from the bar; pictures in a tab of their own that zooms | `StatusBar`, `Encodings`, `files/Disk` (`decode`, `encode`, in `domain.encoding`), `Pictures`, `PadView.picture` |
| 6 | Open files follow the disk: a tab without edits takes the new text, a tab with edits asks Reload or Keep Mine, a deleted file's tab keeps its text and saving writes it again; the watcher follows the folders of open files too | `Pad` (reload), `Unsaved` |
| 14 | Terminal panel under the editor (`` ⌃` `` toggles, `` ⌃⇧` `` a new shell; tabs, scrollback, a drag to resize), Run Task ⇧⌘R over the project's package.json scripts, Maven, Gradle, make, Cargo, Go and Python tasks, Run Tests, Rerun Last Task; a task runs in the login shell's environment; output parsed off the UI thread, at most one screen per frame | `Terminals`, `Tasks`, `terminal/` (`lotus.process`) |
| 9 | Find and replace: the find bar over the shown file (⌘F, ⌥⌘F with replace; ⌘G and ⇧⌘G round the file; match case, whole word, regular expression; matches marked and counted; Replace and Replace All in the tab, undoable), and the sidebar's Search page (⇧⌘F): the open folder's files as Go to File indexes them, searched off the UI thread once typing rests, bounded in files, file size and matches, stopped when the query changes; results grouped by file open at the match; Replace All changes open tabs in memory and rewrites the other files in their own charset and line break | `FindBar`, `ProjectSearch`, `text/Search` | search results |
| 10 | Folder panel menus: New File, New Folder, Rename (a renamed file's tab follows it), Move to Trash and Delete (both ask first; an open tab shows the file gone), Reveal in Finder, Copy Path and Copy Relative Path, and ⇧F2, ⌘K R and Reveal Active File in Project Panel; the tree read as a project: the project's row with its build's name, modules, source, test and resources roots, compact packages, each file's picture in the tree and the tabs, Collapse All and an options menu; External Libraries under the project (Go modules and SDK, Node packages, Cargo crates, a Python venv). Java's jars from the language server wait for step 15, and library files are not read-only yet | `Menus`, `Alerts`, `Tree`, `files/Builds`, `files/Libraries`, `files/Ecosystems`, `files/FileSymbols` |
| 11 | Settings page (⌘,; General, Editor, Panels, search; each setting applies at once and is kept, with the folder panel's options); a save reads the `.editorconfig`, formats when Format on save is on (no formatter until step 15; `FormatText` waits for it), trims and ends with a line break as the settings and the `.editorconfig` say, and takes the line break and charset it names; a file opened takes its indent and line break; autosave a second after typing rests; hot exit: ⌘Q or the close button keeps the unsaved files, or asks first when they are not kept, and the next launch opens them again; workspace restore per folder: tabs, the one shown, carets, scroll and folds, unfolded folders, the terminal and Search panels; both files written atomically off the UI thread, and what typing left written at shutdown. The find bar's toggles are not kept, as Lotuspad does not keep them | `Settings*`, `Prefs`, `Saves`, `SaveFixes`, `files/EditorConfig`, `HotExit`, `Workspace` |
| 13 | Git: diff marks in the gutter that follow each edit and are made exact when typing pauses; tints in the folder panel; the sidebar's Git page beside Files and Search (an activity bar chooses): changes as a list or a tree, grouped, staging and unstaging files and, in the diff dialog, hunks; commit and amend; switch or make branches; fetch, pull, push or publish; history with each commit's files; the caret line's blame after its text; Compare with HEAD. The status is read off the UI thread once things stay quiet, after a change on disk, a save or a change in the repository's git folders (a commit made outside); Project search leaves out the files git ignores. Discard, stash, file history and permalinks are left for later | `Changes`, `GitPanel`, `GitTree`, `Blame`, `FileGit` (`shortId`, `date`; `lotus.git`) |
| 12 | Split panes: Split Right ⌘\\ and Split Down ⌘K ↓, a tab strip per pane, a divider that drags, tabs dragged to reorder, into another pane or onto a pane's edge to split it, ⌘W in one of two panes showing a file only takes it out of that pane, Close Pane, Focus Next and Previous Pane (⌘K ⌘→, ⌘K ⌘←), a press in a pane focuses it; the find bar, the disk's bar and the status bar follow the focused pane; each pane's editor keeps its caret, scroll and undo across splits; the workspace keeps the split (its file is version 2, and version 1 still reads). Lotuspad's preset layouts (Two Columns, …) and its bottom dock are left out | `Panes` |

## Next, in order

| Step | What | From `lotus-pad` | From outside |
|---|---|---|---|
| 15 | Language servers | `lsp/`, `Code`, `Diagnostics`, `Problems`, `References*`, `Symbols`, `Outline`, `Servers` | diagnostics, progress |
| 16 | Markdown preview; extensions and their themes | `markdown/`, `MdPreview`, `Extensions` | |
| 17 | The agent: sessions, composer, tool cards, approvals, review, setup, MCP | `Harness*`, `agent/`, `Chat`, `Review`, `SetupView`, `Mcp*`, … | the agent's stream |
| 18 | Packages for macOS, Linux and Windows; `lotus-pad` retired by its own ADR | `packaging/` | |
