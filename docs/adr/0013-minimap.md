# 13. Minimap

> Vietnamese reader copy: [0013-minimap.vi.md](0013-minimap.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

a press on the band grabs it where it landed, a press elsewhere centres the band on the pointer, and either goes on as a drag until the button comes up, also beyond the strip (the pointer counts as at the nearest point of the strip, so nothing else reacts, no text is selected and no hover opens). One pure function, `MiniScale` in `lotus.core`, maps pointer to scroll for the press, the drag and the band's drawing; the grab lives in the editor's `Area`. A file whose miniature is taller than the strip shows a window of it that slides with the editor, and the drag follows that window. Settings' "Minimap" (`Prefs.minimap`, on by default) and Toggle Minimap in the palette hide it.
