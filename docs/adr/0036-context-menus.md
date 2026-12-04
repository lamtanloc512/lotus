# 36. Context menus

> Vietnamese reader copy: [0036-context-menus.vi.md](0036-context-menus.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted

## Decision

a menu opens as macOS opens one. `Anchor.placement(w, h, margin)` (pure, `lotus.api`): for a right click the corner is `Anchor.POINTER_GAP` (2 px) from the pointer; with no room to the right it flips to the pointer's left, with no room below it opens upward with its bottom at the pointer, and it flips only then; one that fits neither above nor below takes the larger room as its height and scrolls inside it (`Kit.contextMenu`), one taller than the window fills it; for a pressed button it hangs `BUTTON_GAP` below (or above) the button, aligned with its left edge or its right. It keeps the kit's two units from the window's edges whenever the window holds it. The anchor is the pointer's place at the press (`Pointer.contextMenuAt`, `HitTest.pressMessage` for a button's box), never a row's corner. The panel grows from the corner at the anchor (`Motion.popFrom`: a scale about the origin written as the shift that keeps the origin still, so the painter is untouched), short and with no bounce; the box that enters is the panel itself, sized to it, since a box stretched to the window scaled about its own middle used to slide the panel. The editor's menu is long (36 rows), so at a pointer in the middle of a window it takes the room below or above and scrolls; Open Context Menu at the Caret (⇧F10) opens it from the keyboard, hanging from the caret. Laws: `AnchorPlacementLawsTest` (inside the window whenever it fits, corner at the pointer whenever it fits that way, flips only when it must, scrolls in the larger room, hangs from a button's edge), `MenuPlacementTest` (every right-click box of both views, every kind of menu at the middle, the right edge, the bottom and the corner, every button that opens one, in two window sizes, read from the placed tree).
