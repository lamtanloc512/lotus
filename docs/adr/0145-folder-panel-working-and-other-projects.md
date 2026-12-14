# 145. The folder panel shows the working project and the other projects as folding parts

> Vietnamese reader copy: [0145-folder-panel-working-and-other-projects.vi.md](0145-folder-panel-working-and-other-projects.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** In the Editor view another project could be opened only from the title bar's project
  picker or the Agent view's sidebar, and the tree's root row could not fold: a press on it did
  nothing.

## Decision

**Two parts, each folded by its heading** (`ui.files.FolderView.panel`): Working Project, the open
folder's tree with its actions (the not-ready dot, `ReadinessBar.dot`, Expand Selected, Collapse
All, the options), and Other Projects, the projects kept besides the open one with their count,
each a row of its name and its path that a press opens (`FilesMessage.Open`). The tree grows to the
panel's height; Other Projects is at most 64 spaces tall under it, and takes the room when the
working part is folded. Its rows are kept while the list and the theme stay the same.

**What is folded is state**: `Panel.Sections(working, root, others)`, folded by
`PanelMessage.Fold(Panel.Section)`. The root row's press folds the tree (`Section.ROOT`), and
`ProjectTree.rows` then lists the root alone. Revealing a file (`PanelRules.revealed`) opens the
working part and the root again.

**Which projects are other** is pure: `PanelRules.others(projects, owner, root)` keeps the kept
projects' order, leaving out the open folder's project (its owner when git named one) and repeats.

## Consequences

- Laws: `PanelSectionsLawsTest` (folding a part twice leaves every part as it was, folding one
  leaves the others; the other projects keep their order and leave out the open one); end to end,
  `StudioProjectsPanelTest`; shots `studio-tree-projects` and `studio-tree-root-folded`.
- `lotus-parity` finds Studio's panel by its Working Project heading, and lists the panel as a known
  difference from the deprecated `lotus-pad`.
- The folds live for the run; the workspace file does not keep them yet.
