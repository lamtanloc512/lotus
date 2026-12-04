# 4. Controls

> Vietnamese reader copy: [0004-controls.vi.md](0004-controls.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

one shape for every control, the file tab's: a quiet rounded pill. `Kit.Size` (XS, SM, DEFAULT, LG) names a row of `Metrics` (height, corner radius, side padding, icon gap, icon size, text size), derived from the theme's spacing, radius and type scale and multiplied by its text scale (Prefs' `uiSize`), so the workbench font size is the one knob. SM is the tab (7 units, 13 px text, radius md), DEFAULT is 8 units; menu rows are SM too (`Kit.MENU_SIZE`), so a menu's text is the tab strip's. Buttons of every variant, `iconButton`, `segment`, `tab`, `item` (a quiet pressable row or chip), menu rows, `toggle` and inputs (`input(..., size)`, and `framed` plus `lineEditor` for a one-line editor that needs captures or a selection request) read the table; views pick a size and write no radius or control height of their own. A jqwik law in the kit (`MetricsLawsTest`) and one laid out in Lotuspad (`ControlsLawTest`) keep a button, an icon button, a segment and an input of one size equally tall, with one corner radius and one label baseline.
