# 108. A document's positions come from the rope's line index

> Vietnamese reader copy: [0108-rope-positions.vi.md](0108-rope-positions.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-09
- **Status:** Accepted
- **Context:** After ADR 0107 took the minimap off the frame's path, a JFR recording of the same window put 46% of the remaining `RopeTree.charAt` samples behind `Lsp.lineEnd`: `Lsp.pos` and `Lsp.index` counted characters from the start of the text to find each place, so every conversion walked the rope. On a file of 5,000 lines one conversion cost 0.73 ms, and a frame that converts a hundred places — decorations, hovers, squiggles, a completion's edit — spent 73 ms in it, which is the 100 to 250 ms a scroll took.

## Decision

- **A `Rope` answers from its line index.** `Lsp.pos(CharSequence, int)` gives `posInLines`, and `Lsp.index(CharSequence, Pos)` gives `indexInLines`, when the text is a `Rope`: `lineOf` for the line and `lineStart`/`lineEnd` for its ends, in O(log n), where counting is linear in the text before the place. `lineEnd` finds a rope line's end the same way.
- **The counting path stays for every other `CharSequence`.** `pos` and `index` keep counting, and keep the protocol's line ends (LF, CRLF, a lone CR) and the byte order mark, for a `String`: a server's text, a test's text, anything not a rope.
- **What makes the two agree is the document's text.** A rope in Lotuspad holds what `Disk` read, whose `\r\n` and lone `\r` became `\n`, so counting characters and the line index give the same place. The Javadoc of both methods says so, and a law compares them for any text of that shape.

## Numbers

- `LongBench lsp -Dbench.lsp.lines=5000`, 1,000 conversions on a file of 5,000 lines, before → after: `Lsp.pos` 731.9/765.1 ms → 0.46/0.59 ms; `Lsp.index` 727.1/752.0 ms → 0.43/0.53 ms (median/p95 for the thousand), with the same allocation.
- JFR, before: `RopeTree.charAt` 2.3% of the main thread's samples, 46% of them through `Lsp.lineEnd`.

## Consequences

- Every conversion is O(log n) on a document, so a frame's decorations, hovers and squiggles no longer cost more when the file is longer.
- The law is `LspSyncLawsTest.aRopeAnswersWhatCountingTheTextAnswers`, with `positionsFromTheLineIndexAreTheCountedOnes` already there: a rope answers `pos` and `index` exactly as counting its text does.
- A rope built from raw bytes with `\r` in it is outside the contract: it must go through `Disk` (or the protocol's counting path, as a `String`) first.
