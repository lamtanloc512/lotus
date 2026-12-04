# 60. Sessions saved by blocks

> Vietnamese reader copy: [0060-sessions-saved-by-blocks.vi.md](0060-sessions-saved-by-blocks.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted
- **Context:** See [ADR 0009](0009-sessions-on-disk.md) and [`stability.md`](../research/stability.md), "Long sessions". A session was written whole at the end of every turn and at every approval. Each checkpoint held its file's whole text, so a session that edited 100 files over 5 turns was a 14 MB file at 2,000 items: 41 ms to encode, 66 ms to read back, and 14 MB written for every turn however little changed.

## Decision

A session file is written whole once per run, then grows by blocks that hold only what changed. Format version 6 of `SessionCodec`.

- **A text is written once.** A checkpoint's text and a change's before, after and accepted texts are `text` lines of their own, numbered, and the lines that use a text name its number. Equal texts are written once. A text whose file had an earlier version in the file is written as the line edits from that version (`TextDelta`: keep, skip and add runs of lines) when that is under three quarters of its length. The search for edits is bounded (at most 2,000 changed lines and 4 million ints of state), so two large, unlike texts are written whole rather than searched. Laws (`TextDeltaLawsTest`): a patch gives its text back exactly, with or without a final line break and with `\r` kept; a patch that does not fit its base reads as no text, never an exception.
- **A later save adds a block.** `SessionCodec.append(written, saved)` writes the session's fields, the items from the first one that is not the same instance as the one written before, every change (as text numbers), the texts not written before, and an `end` line. `SessionFiles` keeps, per file, what this run wrote to it (`SessionCodec.Written`) and appends the block. The first save of a session in a run writes the whole file (to a temporary file, moved over the old one). So does a save whose file is not the size this run left it, and one whose blocks have grown past the size of the whole file it follows (or 64 KB).
- **A block cut short is passed over.** A crash during an append leaves a block that does not read to its end; it is dropped with anything after it, and the file reads as it was before it. Laws (`SessionCodecLawsTest`): a file and its blocks read as the whole file of the last session; the same file with its last block cut anywhere reads as the file before it.
- **The last line is the summary.** Every `end` line names when it was saved, the title and the counts, and must match what it ends. The History list reads a file's first 11 lines and its last line (from its last 8 KB), so it shows the title and time of the last block.
- **`Session.apply` stays as it is.** Measured per streamed delta: at most 32 µs and 186 KB allocated, at 5,000 items with a reply of 100,000 characters. The cost that grows is copying the item list and the reply's text, both linear and far below a frame. Holding replies in a rope would change every reader of `Session.Reply` for no measurable gain.

At 2,000 items with 100 files edited in 5 turns each, on a CPU:

| | Version 5 | Version 6 |
|---|---|---|
| File | 14,338 KB | 879 KB |
| Encode the whole file | 41.2 ms | 3.4 ms |
| Read it back | 66.0 ms | 4.2 ms |
| A turn's save | 14 MB written | a 4 KB block, 0.4 ms |

Files of versions 1 to 5 read as before; Lotuspad writes version 6, which older versions refuse by name.
