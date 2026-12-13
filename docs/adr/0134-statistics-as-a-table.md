# 134. The Statistics tab is one table

> Vietnamese reader copy: [0134-statistics-as-a-table.vi.md](0134-statistics-as-a-table.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** The Statistics tab (ADR 0124) drew a card per turn and, unfolded, a card per step,
  each with a grid of its figures. A session of twenty steps filled several screens, and the same
  figure of two steps could not be read down a column.

## Decision

**One row per turn, one per step, in fixed columns.** Turn or step; what set it off (the request,
or when the step began, to the millisecond); what it did (its tools with their counts in their
colours, its failures, else its answer); context, output, cache hit, first token, model time,
output speed and tool time; and the total time as a bar of its share of the longest turn beside the
time. The column names stand over the rows and do not scroll. A turn's row is on the muted ground
and folds its steps when pressed; a step's row shows its item in the chat (`HeaderMessage.Open`).
"cache miss" stays on a step whose cached share fell.

**The table's options are kept with its folds** (`Inspect.Figures.totals`, `delta`, `cumulative`;
`HeaderMessage.Table`): a Total row that ends the table with the session's figures
(`Statistics.across`: its turns' as a turn's are its steps') and its counts; each context with what
it grew by since the row before (turn to turn, step to step); and the context as the latest call's
or summed over the steps up to the row (`Statistics.cumulative`), the Total's summed over the
turns. A label beside a switch toggles it too. Expand all and Collapse all stay.

**It still costs nothing while nothing changes.** The rows are records of the turn or step instance
and what is shown of it; a row equal to the one listed before is that instance, and the keyed
`ui.split` in a lazy column draws only rows near the view (ADR 0126).

## Consequences

- The characters a turn's calls returned and the calls-by-tool bar are no longer shown; the counts
  per tool are.
- A session saved before times were kept shows "—" in most cells, as before (ADR 0031).
- Laws: `StatisticsTableLawsTest` (a session's figures are its turns' summed, the cumulative
  context), `StudioStatisticsViewTest` (columns, folds, the options), `StudioTimingViewTest` (the
  context's growth).
