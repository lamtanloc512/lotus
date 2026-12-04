# 44. Closing and selections

> Vietnamese reader copy: [0044-closing-and-selections.vi.md](0044-closing-and-selections.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

closing a tab with unsaved changes asks, as every editor does: a dialog (`Unsaved.Ask`, a `Harness.Dialog`) with Save (Enter), Don't Save and Cancel (Escape); Save writes the file and closes the tab once the write lands (`Pad.Model.closing`, the tabs waiting for their save; a failed save keeps the tab), a new file is named in the Save As bar first (giving up keeps it open); Close Others, Close Right, Close Left and Close All close the clean tabs at once and ask about the edited ones together (Save All); Close Clean leaves them. It replaces pressing ⌘W twice. Selecting text marks where the same text stands elsewhere in the file, in any language and with no server (`Occurrences`: one line of 1 to 200 characters, not blank; case counts; a whole word finds whole words only; at most 2,000, worked out once per text and selection), drawn in the look's `info` colour, ahead of the server's highlights of the symbol at the caret. Laws in `OccurrencesLawsTest` (each place holds the selected text and stays clear of the selection, places are in order and apart, a word finds only whole words, nothing for an empty, blank or multi-line selection); headless in `LotuspadTest` (Save, Don't Save, Cancel, Close All, a new file).
