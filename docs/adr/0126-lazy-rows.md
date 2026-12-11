# 0126. Lazy rows: a long list draws and lays out only the rows near the view

> Vietnamese reader copy: [0126-lazy-rows.vi.md](0126-lazy-rows.vi.md). Keep both in sync in the same commit.

- Status: Accepted
- Date: 2026-12-11
- Area: `lotus.api` (`Style.lazy`, `Node.Box.lazy`, `Node.Split.reveal`), `lotus.core` (`Binds`, `Layout`, `LazyRows`, `Windows`, `Interaction`, `AccessTree`), Lotus Studio's agent lists (`ui.agent`)

## Context

A windowed column ([ADR 0061](0061-windowed-transcript.md)) places only the children near the view, but the view still draws every item and layout still measures every one. In Studio's Agent view a row's context holds the session's size, so each streamed word drew every row of the conversation again. At 4,000 items a streamed word cost 40 ms of view and 70 ms of layout (table below), which breaks CLAUDE.md rule 7: a step must not cost more when the session is ten times longer.

## Decision

A column may be **lazy** (`Style.lazy`, `Node.Box.lazy()`). The rows of its first `Node.Split` are drawn, measured and placed only near what its scrolling box shows.

- **Where it applies.** The column lays out as a column and does not scroll sideways. Every other child is keyed. Without a scrolling box around it, every row is placed. Otherwise the flag does nothing, and `Binds` expands the split as before. The flag is not inherited. The other children are laid out as a column's. Rows never grow.
- **Binds leaves the split in place.** `Binds.resolve` does not expand a lazy column's first split. Layout draws a row (`split.render`, binds expanded) when it places it, and keeps it by key while its item (by identity), its context and whether it is the last row stay the same and the split does not redraw it.
- **What the column remembers.** `LazyRows`, one per column's `NodeId`, handed from one layout to the next in `Layout.Answers`, holds each row's height. A height is measured when the row was last placed, or else it is the mean of the measured ones (32 px before any). The sums are a Fenwick tree, so the top of a row and the row at an offset cost `O(log n)`. A new list is compared with the last by identity, place by place. A row whose item changed keeps its height as an estimate until it is placed again. The column also remembers each row's natural width at the width it is offered and the widest of them (a counted `TreeMap`). It keeps the rows drawn by key, cut back to the last layout's rows once it holds more than 1,024 and four times as many, and an index from key to place. The index is built the first time a key is asked for and then kept up to date by each change.
- **The band.** The rows that touch the view widened by one height of the scrolling box above and below are placed. So are the rows around the row the split asks to reveal (`Split.reveal(key)`), from one view's height above it to one view's height below. The row with `revealed()` then gets its box wherever it is, and the runtime scrolls to it as for any box that asks to be revealed. Rows outside the band take their remembered or estimated height. `Windows.Placed.lazy` records the run of rows placed and the offsets it covers, so `Loop.window` lays the tree out again when the view passes them (ADR 0061).
- **Measured when they come into view.** A row placed is measured at the width it is placed at, and its height replaces the estimate. If the column's height or width then differs from what it told its parent, the same layout runs again from what it just learnt (`Layout.settled`, at most 8 runs, mostly 2). The rows the last change to the list touched, when it touched at most 32 places, are drawn and measured while the column is measured, so a streamed word lays the tree out once.
- **Width.** The column is as wide as the widest of its other children and of the rows measured so far. So with every row placed it is as wide as the eager column, also when its parent centres it.
- **Scrolling holds still.** A scrolling box around a lazy column keeps an anchor in `Interaction.Scroll`: a placed row's key, its place, and its top in the content when it was chosen. When a later layout puts that row elsewhere because rows above it were measured taller or shorter than estimated, the offset and the whole track move by as much (`Interaction.shifted`), so the row stays where it was on screen. The row is found where it was placed, else where the heights above it put it (`Windows.Placed.top`). A jump worked out in one layout (a row revealed, the first overflow) takes its anchor from that layout. A box anchored at its end and pinned there keeps following the end. A box that asks to be revealed is now scrolled into view after the scroll targets followed the new frame (`Interaction.revealed`), not before, so a box that follows its end no longer undoes a reveal in the same step; this holds for every column, lazy or not.
- **Studio.** The conversation (`AgentView.transcript`, and a sub-agent's column), Trajectory (`TrajectoryView`, its revealed row through `Split.reveal`) and Statistics (`StatisticsView`) are lazy columns. Lotuspad keeps its windowed columns.

Laws (jqwik):

- `LazyLayoutLawsTest`: the rows placed cover the view and a margin, follow one another, and each is as tall as it is drawn. Scrolling to any key shows that row. Once every row was measured, the column is as tall as its rows and gaps. The row at the top of the view stays where it is on screen when rows above it are measured otherwise than estimated. With every row placed, the lazy column lays out as the eager one, its boxes equal and as wide, centred or not. A press lands on the row drawn under the pointer. A lazy column with an unkeyed child draws every row.
- `LazyRowsLawsTest`: through any run of rows replaced, appended, removed and measured, and of widths offered, a row's top is the sum of the heights and gaps above it, the row at an offset is the one whose top and gap lie above it, a key's place is its item's place in the list now, and the widest row is the widest natural width measured at the width offered.
- `AccessTreeLawsTest.aLazyRowKnowsItsPlaceInTheWholeList`: a placed row is a list item whose position and set size count the whole list, rows not placed included.

## Measurements

`TranscriptBench` (Studio's tests, not run by `mvn verify`): Studio's Agent view at 1920×1080 with a session of mixed items (requests, thinking, replies, tool calls), a reply streaming at its end. Per streamed word: `Session.apply`, the view with its binds resolved, the layout from the last one, the runtime's refresh. Medians on an Apple M3 Pro, before (windowed) and after (lazy):

| Per call | 100 before | 100 after | 1,000 before | 1,000 after | 4,000 before | 4,000 after |
|---|---|---|---|---|---|---|
| View | 2.00 ms | 0.61 ms | 10.2 ms | 0.50 ms | 38.4 ms | 0.59 ms |
| Layout | 1.89 ms | 1.17 ms | 15.5 ms | 0.92 ms | 66.4 ms | 0.90 ms |
| Refresh | 0.19 ms | 0.17 ms | 0.17 ms | 0.12 ms | 0.15 ms | 0.09 ms |
| Wheel step | 0.12 ms | 0.11 ms | 0.04 ms | 0.05 ms | 0.02 ms | 0.04 ms |
| Wheel through (p95) | 0.23 ms | 0.44 ms | 0.49 ms | 1.30 ms | 1.07 ms | 0.39 ms |
| Laid out again in 240 wheel steps | 11 | 13 | 21 | 27 | 21 | 26 |

Two runs of each gave medians within 10% of these. The view and the layout of a streamed word now cost the same at 4,000 items as at 100. Scrolling through the conversation lays the tree out a little more often (a lazy column also lays out again when its rows' heights settle), each time at most 3.5 ms.

## What it does not cover

- **Focus and Tab** reach only rows that are placed. Tab past the last placed row goes on to what follows the list, as in a windowed column. Runtime state inside a row that leaves the band (a scroll offset, an editor's caret) is forgotten, as for any box that goes.
- **Hit testing** sees only placed rows. Every row on screen is placed, so a press always lands where it is drawn.
- **The accessibility tree** holds only placed rows. Each one says its place in the whole list and the list's size, so a screen reader reads "12 of 4,000". It cannot move to a row that is not placed without scrolling.
- **Find and text selection** read the laid-out tree, so they see only placed rows. A selection copies the text of the rows placed when it is copied. A find over a whole conversation must search the model (the session's items), not the tree, and reveal the row it finds with `Split.reveal`.
- **The scroll bar** reflects estimated heights for rows never placed. Its thumb settles as rows are measured. A row measured at an earlier width keeps that height until it is placed again.
- **What still grows with the list:** the view builds the split's list of items (a reference per item), `LazyRows` compares a new list with the last by identity, and the first key looked up builds the index once. These are reference comparisons, with no drawing or measuring.
