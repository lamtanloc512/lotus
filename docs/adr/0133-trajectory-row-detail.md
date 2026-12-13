# 133. A Trajectory row opens its detail beside the rows

> Vietnamese reader copy: [0133-trajectory-row-detail.vi.md](0133-trajectory-row-detail.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** The Agent view's Trajectory tab (ADR 0124) cut each item to one line, and pressing a
  row switched to the Chat tab to show its item there. Reading a whole tool output, a model call's
  figures or what a request carried meant leaving the trajectory and finding the place again.

## Decision

**Pressing a row picks it; its detail shows beside the rows.** The row lights under the pointer, as
before; pressed, it is drawn on the selected colour with the accent's bar at its left, and the rows
give two fifths of their width to a pane: the row's tag, its turn and step (and sub-agent), a button
that shows the item in the chat (`HeaderMessage.Open`, the old press) and one that closes the pane,
then four tabs over one scrolled reading. Pressing the picked row again closes it
(`HeaderMessage.Pick`, `Pane`, `Unpick`; `Inspect.picked` holds the session, the row's key and the
tab, which another row keeps). A mark of the strip over the rows lights under the pointer and its
tooltip says its row's tag (and tool), when it began and ended and how long it took, a line each
(`lotus.render.Painter` keeps a tooltip's own line breaks; one without stays one line); pressed, it scrolls to the row and picks it (`HeaderMessage.Reveal`), and the picked row's
marks are ringed.

**The readings are pure (`domain.agent.Detail`).** `find` follows a row's key (`i`, `i/j` into a
sub-agent, deeper alike) to its item and stamp. Summary lists its facts — for a model call the
request, context, cache hit, output tokens, time to first token, generation and throughput; for a
tool its name, state, file and sizes; for every item when it started and how long it took — then
the start of its Preview. Preview reads its text as Markdown (a tool's input and output fenced, a
plan as a checklist). Raw is its whole text in the code font. Source lists its fields as the
session keeps them, strings quoted and cut at 4,000 characters.

**It costs nothing while nothing changes.** The picked row's key carries a mark, so only the rows
picked and unpicked are drawn again; `Trajectory.find` keeps its last answer for the same rows and
key; the pane drawn is kept while its item, stamp, row, tab and theme are the same instances, and
Raw lays out at most 200,000 characters.

## Consequences

- A row no longer leaves the Trajectory tab; showing it in the chat is one more press.
- A row whose item went away (a session reloaded shorter) shows no pane; the pick is kept until
  another row is pressed or the pane is closed.
- Laws: `DetailLawsTest` (every row's key finds its item, Raw is whole, Source names every field, a
  call's timings), `HeaderPickTest` (picking twice shows nothing, another row keeps the tab),
  `StudioTrajectoryViewTest` (pressed, pressed again, Source).
