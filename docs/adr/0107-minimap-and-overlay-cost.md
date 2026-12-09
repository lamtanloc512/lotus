# 107. A frame's minimap costs the screen it shows, not the file

> Vietnamese reader copy: [0107-minimap-and-overlay-cost.vi.md](0107-minimap-and-overlay-cost.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-09
- **Status:** Accepted
- **Context:** A JFR recording of a running Lotuspad (827 s, an editor with its minimap open) put 10.7% of the main thread's execution samples in `RopeTree.lineStart`, every one of them reached from `Editors.minimap`: a frame walked the rope once or twice per miniature row and highlighted every one of those lines again, and its per-word search over the line's tokens was a stream. The same recording charged 29.3 GB of `Object[]` to `Interaction$Overlay.<init>` — 35 MB/s on the UI thread — because the record copied five identity maps a frame, maps the frame had just made. Both are costs a frame pays again for the same file, and the first grows with the file's length.

## Decision

- **A miniature row is worked out once.** `Editors` keeps a `Mini` per editor (`NodeId`): the rows worked out so far and the gutter's marks as bars. It is kept while the `DisplayMap` it was made from is the same instance — which `DisplayMap.cached` interns, so the same text, folds, wrap, inline blocks, inlays and width give the same map — and while the highlighter, the strip's width and the gutter's marks are the same. An edit or a resize makes a new map and drops all of it. A row holds its top among the file's rows and its runs of non-blank columns with the colour of each word, so a frame builds only the rectangles of the window it shows.
- **The rows kept are bounded twice.** One editor keeps `MINI_ROWS` (4096) rows, the least recently shown dropped, so scrolling works each row out once; and the miniatures kept are bounded by count (`MINI_EDITORS`, 32) and by the characters of their texts (`MINI_CHARS`, 16 M), the least recently shown dropped, so a closed editor leaves nothing behind.
- **A word's colour is one walk, not a stream.** The runs of a row are sorted, so each word asks the next run that could hold it: no `Stream`, no per-word filtering over the line's tokens.
- **The overlay holds the maps it is given.** `Interaction.Overlay` wraps the four maps of placed nodes in `Collections.unmodifiableMap` instead of copying each into a new `IdentityHashMap`. A caller hands over maps it has just made, comparing those boxes by identity, and does not change them afterwards: a frame's overlay is made and drawn at once, and the public constructor says so.

## Numbers

- JFR, before: `RopeTree.lineStart` 10.7% of the main thread's samples, `Interaction$Overlay.<init>` 29.3 GB of `Object[]` in 827 s; frames that took over 100 ms, 37 of them, 218 ms the longest, while scrolling.
- `LongBench blame -Dbench.lines=5000`, before → after: a frame 0.11/0.32 ms and 69 KB → 0.10/0.20 ms and 63 KB.
- `LongBench minimap -Dbench.minimap.lines=5000` (a file of 5,000 lines with its minimap and syntax colours, 2,814 blocks in the miniature), before → after: a frame that changes nothing 45 → 38 KB; one step of a scroll 2.15/3.83 ms → 1.97/3.16 ms (median/p95) with the same allocation. The step is dominated by the text area's own rows, which this decision does not touch.

## Consequences

- A frame's miniature now costs the rows the strip shows; a file ten times longer costs the same at the same place, and scrolling works out only the rows that come into view.
- The laws are tested in `MinimapCacheLawsTest`: a miniature drawn from the rows kept equals the one a walk from nothing draws (any file length, any scroll), a scroll that moves the window draws what a fresh walk draws, another file is never drawn from the one remembered, and the miniatures kept stay within their bound.
- A caller that keeps a map it passed to an `Overlay` and changes it afterwards would change a frame already made; the record's contract says not to, and every caller is inside `lotus.core`.
- What is left on the scrolling path is the text area's rows, decorations and bars, which this decision does not touch.
