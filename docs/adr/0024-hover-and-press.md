# 24. Hover and press

> Vietnamese reader copy: [0024-hover-and-press.vi.md](0024-hover-and-press.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted

## Decision

the window's own grey is the theme's `muted`, which is also its `accent`, so an accent hover could not be seen on the sidebar, the title bar's tabs and the status bar. Quiet controls now take their hover from `Kit.hover()`, a veil of the text colour (5 to 7% black or white) that shows on the page, a card and the grey alike, `Kit.pressed()` a step more, and raised ones (the shown tab, a sidebar's current row, a picker's chosen row: `Kit.item(size, shown, ...)`, `sidebarItem(..., current, ...)`, `tab`) `hoverShown()` and `pressedShown()` over their border-coloured rest. `Kit.quiet(box)` gives the same to what is clickable but not a button (a status bar fact, the problem counts). A law in the kit (`HoverLawsTest`) keeps each of them at least 8 of 255 away from rest on the page, a card and the grey, and one in Lotuspad (`HoverLawTest`) walks the laid-out tree in the editor with tabs and a folder, the right panel, the Git and Search pages, the agent view's projects panel, the find bar, quick open, a menu, the palette and Settings: every box with a press handler (scrims over the whole window apart) has a hover style whose colour is visibly different from its rest over what is under it. File and folder pictures in tabs, the folder tree and the Git page are one size (`PadView.GLYPH`, 16, a whole fraction of their 64 pixels).
