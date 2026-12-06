# 78. Binds and splits: parts drawn again only when what they read changes

> Vietnamese reader copy: [0078-binds-and-splits.vi.md](0078-binds-and-splits.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted (built: `bind`, `split`, the transcript, a reply's blocks, the kit's styles; the chrome to come)

## Context

[ADR 0059](0059-incremental-frames.md) made a frame reuse what did not change, by node instance. The view still ran from
the root on every frame and found what was unchanged by looking each part up in a memo (`HarnessView.PARTS`). With the
windowed transcript ([ADR 0061](0061-windowed-transcript.md)) layout stayed flat, but the view did not: while an agent
streamed, a frame allocated 1.3 MB at 500 items and 2.1 MB at 2,000 (`LongBench frames`), against rule 7, "cost stays
flat with the session's length". At 60 frames a second that is about 126 MB/s of garbage.

The way out, weighed in [`fine-grained-updates.md`](../research/fine-grained-updates.md): tell the runtime what a part
is drawn from, and let it keep the part while that stays the same. Values held apart from the model, each changed in
place, were left out: the state stays one value, and `update` and `view` stay pure, so tests, replay and the restored
workspace keep working.

## Decision

**A bind is a part drawn from one value.** `ui.bind(value, render)` (`Node.Bind`) is drawn again only when `value` at
its place, its path from the root, differs from the last frame's; otherwise the runtime keeps the node it drew then, the
same instance, so layout and painting take it over whole. The value is a selector's answer over the one model: what the
part reads. Equal values must draw equal nodes.

**A split is a run of a box's children drawn from a list.** `ui.split(items, key, context, redraws, render)`
(`Node.Split`) draws each item under its key. An item is drawn again only when it is new, is another instance than the
one its key had, the context changed, it became or stopped being the last item, or `redraws` says it is drawn every
frame (a clock in it). A list that is the same instance with an equal context costs nothing; a list that grew at its end
costs only its end.

**The runtime resolves them before layout.** `Binds.resolve(tree, table)` in `lotus.core` is a pure function: it
replaces every bind and split with what it draws, reusing the last frame's `Binds.Table`, and gives back the table for
the next frame, which holds only this frame's binds and splits, so it never grows past one frame. A box it walked that
held no bind is not walked again while it is the same instance. `Loop` calls it between the view and layout; layout,
painting, the accessibility tree and the tree dump refuse a bind or split that reaches them.

**A box's children are checked once.** `Node.Box` keeps its children as `Children`, an immutable list known to have no
two keys alike; a box made again with the same children (each `.gap()`, `.padding()` makes one) takes it as it is
instead of copying the list and checking its keys again.

**Lotuspad's transcript is one split.** `HarnessView.rows` splits a session's parts: a row is a part with the line under
its turn and how long the turn took. The live group and the sub-agents' card are drawn every frame. `Steps.parts` keeps
the parts of the lists it cut lately and cuts only from the part the first changed item is in, so the parts before it
are the same instances.

**A reply being written draws only the block that grows.** `HarnessView.reply` draws each Markdown block through a
memo on the block, its place and the reply's looks (`BLOCKS`), so the blocks already written keep their nodes.

**The kit's most common styles are worked out once per theme.** `Kit.text` and the icon buttons take a style made once
for each type and size (`Kit.Looks`), not one built property by property for every text and button of every frame;
`Style.combine` gives back the other style when this one is empty, so a node styled from nothing shares it.

Laws: `BindsLawsTest` (a tree with binds and splits is shown as the tree with each drawn from nothing, whatever the last
table; an unchanged value or item keeps the last instance; a changed one is drawn again and only it; the table holds
exactly the frame's binds; split keys are distinct), `StepsLawsTest` (kept parts are the parts cut from nothing, and a
list that grew keeps its older parts), `KitTest` (text and icon buttons styled once equal those styled from nothing, in
every theme, type and size), `StyleLawsTest` (empty is the identity of `combine` on both sides).

A frame while a reply streams (`LongBench frames`, medians), the view:

| Step | 500 items | 2,000 items |
|---|---|---|
| Before | 1.37 ms, 1,297 KB | 1.50 ms, 2,119 KB |
| The transcript as one split, children checked once, parts kept | 1.16 ms, 1,038 KB | 1.01 to 1.20 ms, about 1,200 KB |
| Icon buttons styled once per theme | 1.15 to 1.22 ms, about 915 KB | 1.07 to 1.28 ms, about 1,080 KB |
| A reply's written blocks kept | 1.14 to 1.17 ms, about 700 KB | 1.22 to 1.33 ms, about 855 KB |
| Text styled once per theme | 1.03 to 1.10 ms, about 660 KB | 0.93 to 1.21 ms, about 825 KB |
| A split finds a changed item at its place | 0.96 to 1.05 ms, about 643 KB | 0.81 to 0.86 ms, about 755 KB |

So a streaming frame takes about half the time and allocates about a third of what it did (about 45 MB/s at 60 frames
a second, against 126), and growing the session from 500 to 2,000 items adds 17% to it, against 63%. Layout stayed at
about 175 and 235 KB. A bind for each part of a long list did not help: the view still built a value per part and the
table a place per part, which cost more than it saved (2,310 KB); a split over the list is the shape for a long list, a
bind the shape for a few large parts. What still grows is a few references per item: the split's arrays, the list of
rows, and the key check of the column's new box.

## To come

- Binds for the chrome (toolbar, header, composer, status bar): about a fifth of what a streaming frame still
  allocates.
- Parsing only the end of a reply being written; today its text is read whole each frame and its blocks compared.
- Splits for the other long lists that keep a hand-written `Memo` (folder panel, Git page, references, problems).
- Selectors held in the node, so a frame where only bound values changed need not run the view from the root.
