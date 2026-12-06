# Updating only what changed

> Vietnamese reader copy: [fine-grained-updates.vi.md](fine-grained-updates.vi.md). Keep both in sync in the same commit.

The question: a long agent session must cost the same per frame whatever its length (rule 7). After
[ADR 0059](../adr/0059-incremental-frames.md) and [ADR 0061](../adr/0061-windowed-transcript.md), layout was flat but
the view was not. This note weighs the ways to draw only what changed, and records what the measurements said. The
decision is [ADR 0077](../adr/0077-binds-and-splits.md).

## Two ways to know what changed

- **Find it.** The view builds the whole tree from the state on every frame; the runtime finds the parts that did not
  change by node instance (ADR 0059), and views memoize parts on what they read. Simple and pure, but the view still
  walks every part, and each lookup builds a key.
- **Be told.** Each changing piece of the page is tied to a value that announces its changes; the runtime updates only
  the nodes tied to what changed, and nothing runs from the root. A list is mapped by key to one node per item, each fed
  by its own item's changes, so a list that changes at one item touches one node.

## Where the values live

Being told needs values that change. Two places were weighed:

1. **Values held apart, each changed in place.** Each part keeps its own changing values and sets them. Cheap and
   direct, but the state is no longer one value: tests that drive the window headless, session replay, the restored
   workspace and "no new state, no new frame" all rely on one value.
2. **Values derived from the one model (chosen).** The model stays the only state and `update` stays pure. A part says
   what it reads as a value computed from the model, a selector's answer, compared with `equals`; the runtime keeps the
   part while the value is equal. One `update` is one transaction: nothing shows half of a change.

## What was measured

`LongBench frames`, a reply streaming into a session of 500 and 2,000 items, the view per frame:

| Step | 500 items | 2,000 items |
|---|---|---|
| Before | 1.37 ms, 1,297 KB | 1.50 ms, 2,119 KB |
| A bind per part of the transcript | 1.38 ms, 1,365 KB | 1.84 ms, 2,310 KB |
| Parts kept by `Steps.parts`, without binds | 1.39 ms, 1,266 KB | 1.73 ms, 1,931 KB |
| A box's children checked once | 1.36 ms, 1,198 KB | 1.51 ms, 1,800 KB |
| The transcript as one split | 1.16 ms, 1,038 KB | 1.01 to 1.20 ms, about 1,200 KB |
| Icon buttons styled once per theme | 1.15 to 1.22 ms, about 915 KB | 1.07 to 1.28 ms, about 1,080 KB |
| A reply's written blocks kept | 1.14 to 1.17 ms, about 700 KB | 1.22 to 1.33 ms, about 855 KB |
| Text styled once per theme | 1.03 to 1.10 ms, about 660 KB | 0.93 to 1.21 ms, about 825 KB |
| A split finds a changed item at its place | 0.96 to 1.05 ms, about 643 KB | 0.81 to 0.86 ms, about 755 KB |

What the allocation profiles showed along the way:

- **A bind per item of a long list costs more than it saves.** The view still builds a value per item, and the runtime
  a place and a table entry per item. A list wants one node for the whole list, which keeps its children by key and
  compares items by instance, allocating nothing for an item that did not change.
- **The cut of the conversation into parts was rebuilt on every frame,** each group copying its items: the largest
  single cost, and a cost of the session's length. Keeping the parts of the lists cut lately, and cutting again only
  from the part the first changed item is in, removed it.
- **Every styling call on a box copied its children and checked their keys,** so a column of 2,000 children styled five
  times checked 10,000 keys a frame. Children checked once, kept as a list known to be checked, removed it for every
  view.
- **Every text and icon button was styled property by property,** two styles per property: hundreds a frame. Their
  styles are now made once per theme.
- **The reply being written was drawn whole on every frame.** Its written blocks are now kept, and only the block that
  grows is drawn.
- **A split that met one changed item built a map of every key** to find where it was. It now looks at the item's own
  place first.
- **What is left is mostly the same at any length:** the chrome, about a fifth of a streaming frame, and the reply's
  text read whole. Binds over the chrome are the next step.

The gain is first memory, then time: a streaming frame now allocates about a third of what it did, takes about half the
time, and grows 17% from 500 to 2,000 items instead of 63%, which is what keeps the collector quiet through a long
session.
