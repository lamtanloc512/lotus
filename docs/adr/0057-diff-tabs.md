# 57. Diff tabs

> Vietnamese reader copy: [0057-diff-tabs.vi.md](0057-diff-tabs.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

the git diff dialog opens larger (1240 × 820, `GitPanel.DIALOG_WIDTH` and `DIALOG_HEIGHT`) and its header carries
**Open in New Tab** (`GitPanel.OpenInTab`): pressing it closes the dialog, goes to the editor view and opens the same
hunks in a tab of the editor's own (`Pad.Diff`, drawn by `GitPanel.tab`), as wide as the editor is, so a whole file's
diff is read without a panel in the way. The tab holds the patch as the dialog read it and shows no buttons: staging,
unstaging and discarding stay in the dialog and the git page, so one place changes the index, and a tab that could not
change it reads as it is (`As the diff was`). The tab names no file (`Tab.path()` is empty), so nothing saves, watches or
reloads it, and workspace restore leaves it out as it leaves out every tab without text of its own. A dialog opened in
the editor view does not offer **Open in Editor** — the file already opens in a tab there — and keeps the way out that
differs; in the Agent view it still does. The Agent view's file and diff dialogs follow the same two rules and open at
1180 × 820. Examples: `GitEndToEndTest` (no Open in Editor in the editor view; Open in New Tab opens a `Pad.Diff` with
the hunks and the changed line on screen).
