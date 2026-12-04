# 13. Minimap

> Vietnamese reader copy: [0013-minimap.vi.md](0013-minimap.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

a press on the band grabs it where it landed, a press elsewhere centres the band on the pointer, and either goes on as a drag until the button comes up, also beyond the strip (the pointer counts as at the nearest point of the strip, so nothing else reacts, no text is selected and no hover opens). One pure function, `MiniScale` in `lotus.core`, maps pointer to scroll for the press, the drag and the band's drawing; the grab lives in the editor's `Area`. A file whose miniature is taller than the strip shows a window of it that slides with the editor, and the drag follows that window. Settings' "Minimap" (`Prefs.minimap`, on by default) and Toggle Minimap in the palette hide it.

A press goes to the line under it (2026-12-04): a press off the band now brings the row drawn under the pointer to the middle of the editor, as near as the file's ends allow (`MiniScale.rowAt`, `MiniScale.centring`), instead of centring the band on the pointer. The two agree for a file the strip shows whole; for a longer one the miniature is a window that slides with the editor, so centring the band went somewhere else than the line that was pressed (in a 3,000-line file a press on line 175 went near line 1,500). The drag that follows starts from there without a jump: the press is held as `Interaction.Hold` (where it was pressed and the band's top then, in `Area.grab`), and `MiniScale.drag` keeps the pointer on the band when it was pressed on it, else moves the band from where the press left it to the file's start at the strip's top and its end at its bottom. Laws in `MiniScaleLawsTest` (a press goes to the row drawn under the pointer, which is in view after it; a drag after a press starts where it left the scroll; a drag stays in the file, follows the pointer's way and reaches both ends; with the whole miniature in the strip the band after a press holds the pointer), headless in `MinimapDragTest`.
