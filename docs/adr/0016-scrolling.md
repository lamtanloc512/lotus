# 16. Scrolling

> Vietnamese reader copy: [0016-scrolling.vi.md](0016-scrolling.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

`scrollY(START | END)` on a column; offsets are runtime state in `Interaction` (by `NodeId`), applied after layout and before hit-test and paint, never seen by `view`. `END` follows new content while the user is at the end. `scrollX()` on a column scrolls it sideways: its children are laid out as wide as the widest wants (the box's width at least), so none is cut short and all are one width; the offset is kept with the vertical ones under `Scrolling.across(id)`, moved by the wheel's or trackpad's sideways turn, with a scrollbar along the bottom. The folder panel scrolls both ways, its rows one size above the code's (`buffer_font_size` + 1, `PadView.treeSize`) and `PadView.treeRow` tall. Laws in `ScrollXTest` (every row as wide as the widest, offsets between the start and the end, placing moves the rows by the offset); headless in `FolderPanelScrollTest`.

Panning (2026-12-05): `box.pans()` (`Style.pans`, not inherited) on a scrolling box moves it with the pointer: the button held down on it, or on anything inside that is not pressed or dragged, and moved, scrolls it the other way by as much, at once, within its range (`Pointer.Panning`, `Interaction.panned`). It sends nothing; a press that does not move is still a press and a double press still one. Laws in `PanTest`. A zoomed picture pans (ADR 0064).

A thumb under a layer is not drawn (2026-12-06). The scrollbar thumbs are drawn after the whole tree, so the conversation's thumb showed through a sub-agent's dialog over it. `Interaction.overlay` now leaves out a thumb when something drawn after its scrolling box (a later sibling of the box or of an ancestor: a dialog, a menu, a scrim) fills a background under the thumb's centre (`Interaction.covered`; only boxes whose bounds hold that point are looked into). A layer with no background (a menu's catcher of presses) or elsewhere (a toast) leaves it. Tests: `ScrollbarCoverTest`.

Revealed sideways (2026-12-06): a box that asks to be revealed (`Style.reveal`) inside a box that scrolls sideways moves that box the least that shows it whole, or its left edge when it is wider (`Interaction.revealAcross`), at once as the wheel moves it. The Editor view's session tabs use it: the shown one scrolls into view in their strip. Laws in `RevealTest` (wherever it moves, the chosen box is on screen; one already in view moves nothing).
