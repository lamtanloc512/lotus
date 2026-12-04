# 27. Panel widths

> Vietnamese reader copy: [0027-panel-widths.vi.md](0027-panel-widths.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted

## Decision

the window gives way before the text. The content panel keeps its basis (`PadView.CONTENT_BASIS`, 360) and never gives it back; the sidebar and the right panel are fixed widths with `Style.shrinkTo(floor)` (`Prefs.SIDEBAR_MIN` 140, `Prefs.PANEL_MIN` 200), so a row that overflows takes width from them, in proportion, down to their floors, and a fixed width without it never shrinks (a law in `LayoutShrinkToTest`). Dragging asks for no more than the window leaves: `Prefs.most(max, min, row, others)` from the splitter's parent box (`Drag.within`), `PANEL_MAX` 1400 and `SIDEBAR_MAX` 520 where the window is wide. The editor view's right panel had `grow(1)` and shared the free room with the content, so its splitter followed the pointer at half speed; both panels are exactly the chosen width (`grow(0)`), and `PanelWidthLawsTest` drags each splitter in both views and asserts it moved by the pointer's distance, that the content keeps its basis and both panels stay inside the window for any window and chosen widths, and that a move costs one view, no command and no preference write until the button is let go (`FrameBench resize` measures it: a drag move is one view of 1.1 to 1.7 ms and one layout of 0.6 to 0.9 ms). Split panes keep 160 px on each side (`Panes.clampRatio`). The terminal panel's height is bounded too: a column gives a fixed height with `shrinkTo` back once its growers have none left (`LayoutShrinkToTest`), and its edge drags 1:1 from the height shown.
