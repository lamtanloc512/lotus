# 77. Review: dense rows, unfolding, bands between the sides

> Vietnamese reader copy: [0077-review-bands-and-unfolding.vi.md](0077-review-bands-and-unfolding.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

The review dialog drew each diff row with the editor's line height plus padding, so a hunk took much of the screen.
It showed each hunk with three lines of context and nothing more: to see the code between two hunks the user had to
open the file. Its Split view aligned the two sides row by row with blank rows where one side had no line, so a run of
changes and the place it went to were never drawn as one thing, and keeping or reverting a hunk was not offered there.

## Decision

- **Dense rows** (`DiffCode.dense`): the review draws every diff row exactly `DiffCode.rowHeight(size)` pixels tall
  (`round(size × 1.42)`, 18 px at 13 px code), the code at line height 1.3 with no padding above or below. Hunk headers
  lose half their padding. Other diffs (the transcript, the right panel) keep their rows.
- **Unfolding** (`Unfold`, pure, laws in `UnfoldLawsTest`): a file's hunks sit at spans of its whole line diff
  (`Unfold.spans`); the lines between, before and after them are pieces (`Unfold.pieces`): `Hunk`, `Shown` (unfolded)
  or `Hidden`. A hidden run is a row saying how many lines it holds: one press shows a run of 20 lines or fewer
  (⇕), else ↑ unfolds the 20 lines just above what follows it, ↓ the 20 just below what precedes it, and Show all the
  rest (`Review.Expand(path, from, to)`). The dialog keeps the unfolded spans per path (`Review.Open.unfolded`, a
  union by `Unfold.reveal`). Unfolded lines are drawn as context and take comments like any line.
- **Bands between the sides** (`Ribbons`, pure, laws in `RibbonsLawsTest`): in Split each side lists a hunk's lines
  in a column of its own, and a gutter of `Review.GUTTER` (56 px) between them draws a curved band for each run of
  changes (`Ribbons.blocks`), from its rows on the left to its rows on the right, as a `Node.Drawing`. A run that only
  removes is red, one that only adds green, one that replaces grey. The rows' height is fixed, so the drawing's rows
  match the code's. Unfolded lines stay aligned row by row with an empty gutter. Where a band meets a side with no
  rows (an insertion on the left, a deletion on the right), a 1 px line in the band's edge colour crosses that side's
  code between the two rows, so the place the other side's lines go in shows (`Ribbons.gaps`, 2026-12-07); it takes
  no room and no pointer.
- **Keep and Revert per hunk**: on a session's changes (not the Git page's, not while the agent works), Split puts
  two small icons with no box behind them on the gutter's edges, level with the first row of the hunk's first band:
  Revert (», take the before side over) at the left edge and Keep (✓, keep the after side) at the right; Unified puts
  Keep (✓) and Revert (↶) in the hunk's header. They send
  `Harness.AcceptHunk` and `RejectHunk`: a kept hunk leaves the review, a reverted one leaves the file through the
  three-way merge that keeps the user's later edits.
- A comment being written on a line of a hunk drawn side by side opens below the hunk.
