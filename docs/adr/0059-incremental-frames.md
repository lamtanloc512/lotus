# 59. Incremental frames

> Vietnamese reader copy: [0059-incremental-frames.vi.md](0059-incremental-frames.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted
- **Context:** See [`stability.md`](../research/stability.md), "Long sessions". A long agent session got slower with its length. Every message built the whole view, laid out the whole tree and walked it several times per input event. At 2,000 items a streamed word cost 77 ms of view and 80 ms of layout on a CPU, and a pointer move 23 ms.

## Decision

A frame does again only what changed. The view stays a pure function of the state, and the runtime reuses what it found for the parts that are the same.

- **The same node instance is the same layout.** `Layout.measure(root, viewport, text, previous)` takes over what the last layout found, by node instance: sizes by width, min-content widths, and a placed box when the node is placed in the same rectangle. A box taken over whole brings its subtree with it, which is not walked. `Measured` keeps what its run found (`Layout.Answers`) for the next run only, so nothing grows past one tree. The reuse needs the same `TextMeasurer`. Law (`LayoutReuseLawsTest`): the result equals a layout from nothing, whatever was laid out before and in whatever viewport. `Loop` lays out each new state this way.
- **A view keeps the instance of a part that did not change.** A part is memoized on exactly what it reads, so equal inputs give the same node: `HarnessView.PARTS` keys a part of the conversation by its items, the session's id, phase and busy state, whether it is last, the open and unclipped cards, the backend, the file changes, the display settings, the syntax theme, the folder and the theme. Sets and maps that are replaced, never changed, are compared by identity (`Same`); the session's changes, copied with every event, are interned once a frame. The live group and the sub-agents' card read more of the session and are built every frame. A memo is sized to the session (8,192 entries), since a view that draws every part in order misses every lookup once there are more parts than entries.
- **No new state, no new frame.** A frame whose messages all give back the same state instance does not render or lay out (`Loop.frame` returns `false`), unless one of them failed or the last tree is stale.
- **A step visits only what it needs.** `Index` lists, in one walk per laid-out tree, what the interaction machine looks for on every step (focusables, boxes to reveal, styled, entering, leaving and cycling boxes, the chord sink). A refresh passes over editors whose text, selection request and scroll did not change. A step on the same laid-out tree whose scroll offsets, colour tracks, hover, press and motion setting are the ones the last step gave keeps that step's offsets and tracks (`Interaction.Synced`); see `stability.md`, "Resizing the window".

At 2,000 items (42,976 boxes), medians on a CPU, before and after:

| Per call | Before | After |
|---|---|---|
| View | 77.35 ms | 6.16 ms |
| Layout | 80.22 ms | 2.25 ms |
| Clock tick | 8.79 ms | 1.01 ms |
| Pointer move | 22.89 ms | 1.64 ms |
| Refresh after a message | 59.38 ms | 15.22 ms |
| Heap after GC | 36 MB | 39 MB |

Not done here: scroll offsets are still applied by copying the laid-out tree (`Scrolling.shift`) rather than as a translation when painting and hit-testing, so a wheel step and the first step on a new tree still walk it; and the transcript is still built and laid out whole, not only near the viewport. `lotus.api` has no `Ui.lazy` yet: memoizing a part in the view (a `Memo` in Lotuspad) is the one way to keep its instance.
