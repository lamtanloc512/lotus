# 116. A key costs the lines it changes, not the file

> Vietnamese reader copy: [0116-flat-keystroke.vi.md](0116-flat-keystroke.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Proposed
- **Context:** Rule 7 of `CLAUDE.md` says a key must not cost more when the file is ten times longer, but `FrameBench big` (a generated Java file, the raster painter, an M3 Pro) measured `view` at 2.4 ms a key at 10,000 lines and 7.3 ms at 50,000, with 5.4 and 16 MB allocated a key. A key typed at 90% of the file was worse: a frame took 23 ms at 10,000 lines and 65 ms at 50,000, 46 ms of it in `Interaction.overlay`, with 103 MB allocated a key. JFR found four causes, each a fact about the whole file that was worked out again whenever the text was a new instance, which every key makes:
  - `Runnables.cached` (the gutter's run buttons) was a memo by the text's identity, so every key ran `Runnables.find` over the file: `Rope.toString`, a split into lines and a regex pass per line. That was 47% of the execution samples of a run at 50,000 lines, and `find` with its `Rope.toString` was about 60% of the sampled allocation.
  - The minimap asked `Highlights.rows` with the `Editors.Mini` itself as the key (ADR 0107), and an edit makes a new `Mini`, so each key lexed from line 0 down to the rows on screen. Typing at 90% of a 50,000-line file put 98% of the samples of `Interaction.overlay` in `Highlights.line` reached from `Editors.miniRow`. Each `Mini` also left one more entry in the memo of `Highlights`.
  - `Editors.longest` (the width the text can scroll sideways, asked once the caret is scrolled right) was a memo by the text's identity: each key ran `Rope.toString` over the file and read every character.
  - `Brackets.partner` copied 200,000 characters around the caret into a string, twice a frame, before it checked that the character was a bracket at all.
  With lines wrapped, `DisplayMap` took the rows of the lines an edit did not touch from the map before it, but copied them line by line over the whole file.

## Decision

- **Which lines an edit changed is one function.** `Lines.changed(was, now)` gives the first line that may differ, the last in each version, and `shift()`, from the ropes' `commonPrefix` and `commonSuffix`: two versions of one rope share all but the edited path, so it costs the walk down to the edit. `DisplayMap`'s reuse calls it, and so does each fact below.
- **A fact about the whole file is kept with the text it is about, and carried to the next version by the lines that changed.** It is never worked out again only because the text is a new instance.
  - **Run buttons: a checkpointed scan.** Each language's finding is a pure step over a line and the state before it (`Runnables.Scanner`: the package, the types the line is inside, the brace depth, a pending test annotation, an open block comment, and so on). `Runnables.Scan` keeps the state before every `MARK` (32) lines and each line's hit. A new version is scanned from the mark above the edit, and at each old mark below the edit (moved by `shift`) the scan stops as soon as its state equals the state the old scan had there; the old scan's marks and hits from that mark on are then taken, moved. A JVM suite is a hit too (`Outer`, the type declared outside any other), so the suites are made from the hits, not from line numbers kept in the state. The scans are kept per document (`Pad.Doc.id`), at most 32 of them and 64 M characters. `Runnables.find` is the same scan from the first line.
  - **The longest line: a histogram.** `LineLengths` counts the lines of each length, tabs expanded. An edit takes away the lengths of the old version's changed lines and adds the new ones, and the longest line is the largest length left. It costs the changed lines and the number of distinct lengths, which is bounded by the longest line, not by the number of lines. `Editors.longest` carries it from the remembered version of a rope that shares the most with the new one.
  - **The minimap's colours: one memo per editor.** The key in `Highlights` is `MiniLines(editor)`, so the states above an edit are kept as they are for the text area. Each frame asks `Highlights.rows` once, for the lines of the rows the miniature has not worked out yet, instead of once per row.
- **`Brackets.partner` checks the character before it copies the window.** A caret next to no bracket, the usual case, costs one `charAt`.
- **A wrapped map with no folds copies whole runs of rows.** The rows before the edit and the rows after it are copied with `System.arraycopy` and one loop that adds the shifts; only the changed lines are cut again. Folds keep the line-by-line path.

## Laws

- `RunnablesScanLawsTest`: a scan carried across any chain of edits finds what `find` finds on the result, in every language; a key typed in the middle of a file of 400 lines or more reads at most `2 * MARK` lines again.
- `LineLengthsLawsTest`: lengths carried across any chain of edits equal the lengths counted anew; the counts add up to the line count, and the longest is the widest line expanded.
- `LinesChangedLawsTest`: lines before `first` are the same in both versions, and lines after `last` are the old lines after `lastWas`.
- `DisplayMapLawsTest.aMapWithNoFoldsMadeFromTheOneBeforeEditsIsTheMapMadeAnew`: a map carried across a chain of edits with no folds is the map made anew.
- `MinimapCacheLawsTest.aKeyTypedFarDownALongFileColoursTheLinesAroundIt`: a key at the end of a file of 3,000 to 6,000 lines lexes fewer than a quarter of its lines, and the miniature equals the one drawn from nothing; with the old key the same test lexed 3,153 lines for one key.

## Numbers

`FrameBench big` (`-Dbench.lines`, `-Dbench.at` for where the keys are typed), `editor` (2 MB, 45,296 lines), an M3 Pro, raster paint; a key, in ms, median/p95, and the allocation per key. After is two runs; this machine's medians move by about 20% between runs.

| Scenario | Lines | Before: total | Before: view | Before: alloc | After: total | After: view | After: alloc |
|---|---|---|---|---|---|---|---|
| top of file | 10k | 13.2/17.2 | 2.41 | 5.4 MB | 11.9/15.3, 15.7/28.4 | 1.22, 1.84 | 2.1 MB |
| top of file | 50k | 18.9/31.2 | 7.34 | 16.2 MB | 13.8/22.5, 14.1/19.7 | 1.50, 1.55 | 2.1 MB |
| top, wrapped | 10k | 11.7/15.2 | 2.03 | 5.4 MB | 11.5/14.8, 11.6/15.6 | 0.94, 1.07 | 2.0 MB |
| top, wrapped | 50k | 17.2/27.7 | 6.97 | 16.1 MB | 14.0/26.6, 14.6/29.0 | 1.26, 1.30 | 2.0 MB |
| at 90% | 10k | 23.3/29.1 | 2.56 | 23.2 MB | 14.0/20.9, 14.2/24.7 | 1.63, 1.64 | 1.8 MB |
| at 90% | 50k | 64.5/69.1 | 7.69 | 103.4 MB | 15.1/37.2, 13.5/22.1 | 1.76, 1.53 | 2.1 MB |
| at 90%, wrapped | 10k | 21.9/24.5 | 2.28 | 22.7 MB | 10.0/12.1, 11.1/13.3 | 0.94, 1.00 | 1.7 MB |
| at 90%, wrapped | 50k | 62.6/68.3 | 7.32 | 104.7 MB | 12.9/21.1, 12.3/21.8 | 1.32, 1.18 | 2.0 MB |
| `editor` | 45k | 19.8/30.2, 17.8/25.2 | 7.15, 6.72 | 14.6 MB | 11.8/14.9, 15.2/22.7 | 1.16, 1.67 | 2.1 MB |

At 90%, `interaction` (where the editor's view is drawn) went from 10.4 ms at 10k and 46.0 ms at 50k to 1.4 ms at both. `input` at 50k went from 1.06 to 0.41 ms. Scrolling, which none of this touches, is unchanged.

## Consequences

- A key costs what it changes and what the screen shows: the totals above are the same at 10,000 and 50,000 lines within this machine's noise, and the allocation per key is 2 MB at both sizes.
- Still not flat:
  - An edit that changes the scan's state for the rest of the file (an unclosed `{`, an opened `/*`, a changed `package` line) rescans to the end once; the next key is local again.
  - Some work per key is still proportional to the file, at memory-copy speed: `Highlights` copies its array of line states (one `int` per line it knows) when an edit falls above the last line on screen; a wrapped map copies its three `int` arrays; a scan copies its marks (one per 32 lines).
  - A scan's hits after the edit are moved, and the run buttons are built, once per runnable a key.
  - A wrapped map with folds still copies its rows line by line.
  - Opening a file, or the first frame of a text with no earlier version, still reads it whole.
- `lotus-studio` has its own copy of `Runnables` (`lotus.studio.domain.runnables`), which still finds by the text's identity; this decision does not change it.
- A fact about the whole file that a view or a step needs is kept as `Scan`, `LineLengths` and `DisplayMap` are: with the text it is about, carried to the next version through `Lines.changed`, and checked by a law that the carried value equals the one worked out anew.
