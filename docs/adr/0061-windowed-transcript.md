# 61. Windowed transcript

> Vietnamese reader copy: [0061-windowed-transcript.vi.md](0061-windowed-transcript.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** See [ADR 0059](0059-incremental-frames.md) and [`stability.md`](../research/stability.md), "Long sessions". After the frames that reuse, a long conversation still placed every item: 171,526 boxes at 8,000 items. Each new tree was shifted by its scroll offset box by box, its `Index` walked every box, and each wheel step built a shifted tree, so a refresh took 128 ms and a wheel step 55 ms at 8,000 items, and the heap held 117 MB.

## Decision

A column may be **windowed** (`Style.windowed`, `Node.Box.windowed()`), like CSS `content-visibility: auto`. It measures every child, so its height and the scroll bar are exact, but arranges only the children near what its scrolling box shows. The transcript's column is windowed.

- **Where it applies.** The column is inside a scrolling box (`scrollY`), lays out as a column, does not wrap or scroll sideways, and every child is keyed. Otherwise the flag does nothing. The flag is not inherited.
- **The band.** Children that touch the shown part of the scrolling box, widened by one of its heights above and below, get boxes. The rest get none, and take their room. Laws (`WindowedLayoutLawsTest`): a child with a box has the box it has unwindowed; the column is as tall as unwindowed; every shown child has a box and the boxed children are one run; laying out again from the last layout equals a fresh layout; a column with an unkeyed child places them all.
- **Layout is for an offset.** `Layout.measure(tree, viewport, text, previous, Windows)` lays out for each scrolling box's offset as shown on screen (`Interaction.windows`, a scroll track's current value while it moves). `Measured.windows()` names each windowed column, its run of boxed children, and the offsets for which that run still covers the view (`Windows.Placed.covers`). A column that was windowed is not taken over from the last layout by identity.
- **Scrolling far lays out again without the view.** After each step, the host asks `Loop.window(Interaction.windows(state))`. When the laid-out tree no longer covers the offsets, the loop lays the same tree out again (no view call, the measured sizes all reused) and the host sends a `Refresh`. A smooth scroll to the start re-lays out several times as the track moves, each time only the band.
- **A child that comes back neither enters nor leaves.** `Stage` keeps the windows of its last layout. A box whose column holds its key without a box is not new when it appears and is not gone when it disappears, so `enter` and `exit` play only for items added to or removed from the list.

Medians on a CPU (`LongBench frames`), before and after, at 2,000 items (42,976 boxes unwindowed) and 8,000 items (171,526):

| Per call | 2,000 before | 2,000 after | 8,000 before | 8,000 after |
|---|---|---|---|---|
| Boxes placed | 42,976 | 360 | 171,526 | 360 |
| Refresh after a message | 13.3 ms | 0.40 ms | 128 ms | 0.39 ms |
| Wheel step | 8.2 ms | 0.08 ms | 55 ms | 0.09 ms |
| View | 6.1 ms | 3.4 ms | 26 ms | 8.6 ms |
| Layout | 2.3 ms | 1.0 ms | 15 ms | 4.1 ms |
| Clock tick | 0.97 ms | 0.02 ms | 5.1 ms | 0.02 ms |
| Pointer move | 1.87 ms | 0.05 ms | 8.8 ms | 0.05 ms |
| Heap after GC | 39 MB | 31 MB | 117 MB | 86 MB |

The view also got cheaper because the parts it builds now compare by a hash taken once (the syntax and the theme) and a turn's end is memoized. Wheeling through 8,000 items, 240 steps up then back down, laid the tree out again 16 times, at most 4.1 ms each; a wheel step's median stayed at 0.07 ms.

What it does not do yet:

- A text selection, its Copy and Tab focus see only children with boxes, so a selection copies the text of the children placed when it is copied.
- Runtime state inside a child without a box is forgotten as for any box that goes: a scroll offset inside it, an editor's caret and undo. Transcript items hold none that matter.
- View and layout still visit every item (memo lookups, measured sizes), so they grow with the transcript, by a small amount per item.
