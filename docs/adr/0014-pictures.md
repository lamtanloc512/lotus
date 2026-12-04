# 14. Pictures

> Vietnamese reader copy: [0014-pictures.vi.md](0014-pictures.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted
- **Context:** See [`pictures.md`](../research/pictures.md)

## Decision

`Node.Picture` (`ui.picture(image)`) shows an `Image`, a value holding the encoded bytes with the format and pixel size read from the header in pure Java (`Image.of`: PNG, JPEG, GIF, WebP, BMP; never throws), so layout sizes it without decoding. Make the image once where the file is read and keep it in the state. Layout keeps its proportions when one side is free; `Layout.fit` draws it inside its box, centred (`CONTAIN` or `SCALE_DOWN`). The renderer decodes each instance once, frees it when the program drops it (weak reference) and bounds the cache; a picture it cannot decode is a faint tile, never an exception.
