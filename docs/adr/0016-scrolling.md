# 16. Scrolling

> Vietnamese reader copy: [0016-scrolling.vi.md](0016-scrolling.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

`scrollY(START | END)` on a column; offsets are runtime state in `Interaction` (by `NodeId`), applied after layout and before hit-test and paint, never seen by `view`. `END` follows new content while the user is at the end. `scrollX()` on a column scrolls it sideways: its children are laid out as wide as the widest wants (the box's width at least), so none is cut short and all are one width; the offset is kept with the vertical ones under `Scrolling.across(id)`, moved by the wheel's or trackpad's sideways turn, with a scrollbar along the bottom. The folder panel scrolls both ways, its rows one size above the code's (`buffer_font_size` + 1, `PadView.treeSize`) and `PadView.treeRow` tall. Laws in `ScrollXTest` (every row as wide as the widest, offsets between the start and the end, placing moves the rows by the offset); headless in `FolderPanelScrollTest`.
