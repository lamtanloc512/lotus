# 137. A dragged tab moves under a closed hand and lands at a bar

> Vietnamese reader copy: [0137-tab-drag-cursor-and-drop-bar.vi.md](0137-tab-drag-cursor-and-drop-bar.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** A tab dragged in a tab strip kept the plain arrow, as anything pressable and dragged
  did, and the place it would land was told by outlining the whole tab it would land on (or the
  whole strip, at its end): which side of that tab was left to guess.

## Decision

**A new pointer shape, `Cursor.MOVE`.** The runtime shows it for the whole drag of a box that is
also pressed (moved to another place, as a tab is); a box dragged without a press keeps the resize
arrows, and a dragged box's own cursor still wins (`Pointer.shape`). The desktop host maps it to
JWM's new `MouseCursor.MOVE`: the theme's `grabbing` cursor on X11 (else `closedhand`, `dnd-move`,
`move`, then the core font's fleur), `closedHandCursor` on macOS, `IDC_SIZEALL` on Windows.

**Where it lands is a bar.** A two-wide bar in the primary colour stands on the side of the tab it
would land on where it lands: after it when the tab comes from before it, else before it
(`Panes.after`, the order the drop applies), or after the last tab when it lands at the strip's end.
The bar is a layer over the tab (a stack, pressed through), so no tab moves while the drag goes on.

## Consequences

- Every pressable, draggable box in lotus-ui now shows the closed hand while dragged.
- A Windows build of JWM older than this change draws the default pointer for `MOVE`.
- Laws: `DragCursorTest` (a pressable thing is moved with the closed hand, for the whole drag),
  `StudioPanesTest` (the bar is before the tab it lands before and after the one it lands after,
  and gone once dropped).
