# 148. Diffs show side by side, joined by bands

> Vietnamese reader copy: [0148-split-diffs-with-bands.vi.md](0148-split-diffs-with-bands.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** Lotus Studio's diff dialog and review showed a change in one column only; the first
  Lotuspad's review also showed it side by side, each side's lines in a column of their own and each
  run of changes joined across a gutter by a curved band.

## Decision

**A setting chooses the layout**: `git.diff_view` (Settings › Version Control › Diffs), `unified`
or `split`, read and written through `DiffView.split` and `DiffView.layout`; the diff dialog's and
the review's headers have a Unified | Split switch that sets it.

**Split is drawn as the first Lotuspad drew it**: per hunk, the old file's lines on the left and the
new file's on the right, each in a column of its own with its line numbers, rows of one height
(`ConflictDialog.rowHeight`), and a gutter between whose bands join each run of changes
(`domain.git.Ribbons`, copied from `lotus-pad`: blocks, gaps, the drawing); a side with none of a
run's lines has a thin line where the other side's lines go in (`ConflictDialog.sides`). Both sides
keep the syntax colours, the lexer's state kept apart for the old and new text. Before and After
name the sides. In the review a press on a line on either side picks it for a comment, written under
its hunk.

## Consequences

- An untracked file's whole-file hunk shows as one band from nothing on the left.
- Laws: `RibbonsLawsTest` (each removed line counted once on the left, each added once on the
  right, in order; blocks never overlap; a gap for each block with no rows on a side); shots
  `studio-git-diff-split` and `studio-review-split`.
