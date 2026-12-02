# Pictures in the node tree

> Vietnamese reader copy: [pictures.vi.md](pictures.vi.md). Keep both in sync in the same commit.

Decision of 2026-12-02, for the viewer half of task 1.13 in [`lotuspad-plan.md`](lotuspad-plan.md).

## The question

A view must be able to show a PNG, JPEG, GIF, WebP or BMP. Three constraints shape how the picture reaches the node:

- `lotus.core` lays the tree out and may only read `java.base`, so it cannot decode a picture. It still needs the picture's size in pixels.
- `view` runs every frame and must stay cheap: nothing decoded, copied or hashed per frame.
- The runtime compares nodes, so a picture's equality must be cheap and must mean what it says.

## Two routes

| | Read the size from the header, in pure Java | Decode once in a `Cmd` through `lotus.render` |
|---|---|---|
| What the node holds | The encoded bytes, the format and the size | A handle to decoded pixels, or an id into a renderer table |
| Who decodes | The renderer, at its first paint, cached | The command, before the view sees it |
| Native memory | Owned by the renderer, which knows when a picture leaves the screen | Owned by a value in the model; who frees it when the model drops it? |
| Headless and layout | Size known without Skia: tests, the tree dump, layout all work | Layout needs the handle's size; headless needs Skia |
| Cost | A few dozen lines per format, property-tested | A native resource in the functional core |

The second route puts a resource with a lifecycle in a value (against `paradigm-choice`: "FP code must not hold references to lifecycle-bearing OOP objects"). The first keeps the model pure and the native memory in the shell. We take the first.

## The decision

- `lotus.api.Image` is a value: the encoded bytes (copied in, handed out read-only), the `Format` and the width and height in pixels. `Image.of(bytes)` reads only the header (PNG's IHDR, GIF's logical screen, BMP's info header, WebP's VP8, VP8L and VP8X chunks, JPEG's first start-of-frame) and returns empty for anything else. It never throws. Equality is by bytes, with the hash computed once; the same instance compares at once.
- A program makes an image once, where it reads the file (inside a `Cmd`), keeps it in its state and passes the same instance to every view. Nothing per frame.
- `Node.Picture(image, fit, style)` is a leaf, built by `ui.picture(image)`. Layout sizes it from its pixel size, one logical pixel per picture pixel: nothing set, its natural size scaled down to the width it is given; only `width`, the height that keeps its proportions; only `height`, the width that does (at most the width it is given); both, `grow` or a stretching parent, the box it is given. `Layout.fit(picture, box)` says where in its box it is drawn: proportions kept, centred, never outside the box, as large as fits (`CONTAIN`) or no larger than its natural size either (`SCALE_DOWN`), the two `object-fit` values a viewer needs. The style's background fills the part the picture covers, so transparent pixels show it.
- The tree dump prints `picture png 640x480 [x,y wxh]`, so headless tests read it.
- The renderer (`PictureCache` in `lotus.render`) decodes a picture at its first paint with Skia's codec into raster pixels and keeps them. It knows a picture by its instance, held through a weak reference: when the program drops the image, its pixels are freed at the next paint. It also keeps at most 64 pictures and 512 MB of pixels, dropping the least recently drawn. A picture over 64 M pixels is not decoded. A picture that fails to decode (or is too large) is remembered as failed and drawn as a faint tile with a hairline edge; the paint never throws.

## Laws, and where they are tested

| Law | Test |
|---|---|
| `Image.of` never throws, for any bytes, and never reports an empty picture | `ImageLawsTest` (lotus-api) |
| For a generated header of each format, `Image.of` gives back the format and size written | `ImageLawsTest` |
| Nothing set: the size is the pixel size when it fits the width, else the width it is given, proportions kept | `PictureLayoutLawsTest` (lotus-core) |
| One side set: the other keeps the proportions (for a set height, when there is room) | `PictureLayoutLawsTest` |
| Placed without stretching, the laid-out box keeps the picture's proportions | `PictureLayoutLawsTest` |
| The drawn rectangle is inside the box, centred, proportions kept; `CONTAIN` meets two sides; `SCALE_DOWN` never exceeds the natural size | `PictureLayoutLawsTest` |
| Every flex law holds with pictures among the leaves | `LayoutPropertiesTest` (the random trees now hold pictures) |
| A solid picture's pixels are exactly where layout put it; each format decodes; decoded once over frames; freed when unreachable; bounded | `PictureTest` (lotus-render) |

## Not done

Zoom and pan, animation (a GIF shows its first frame), EXIF orientation of JPEGs, SVG (it is text), HiDPI sources at two pixels per point.
