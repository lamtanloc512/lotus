# 70. A render thread on macOS

> Vietnamese reader copy: [0070-render-thread.vi.md](0070-render-thread.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** Every phase of a frame ran on the UI thread: update, view, layout, paint, the GPU flush, the wait for a drawable and the present, which JWM made with the window's Core Animation transaction (it waits for the GPU to schedule the work). A frame that waited on the GPU held up the next event. JWM's display link also never stopped once started, so a window at rest woke a thread on every refresh. [ADR 0069](0069-our-own-jwm.md) made both changeable.

## Decision

On macOS with Metal, the UI thread records each frame and a render thread draws it.

- **The UI thread records, the render thread draws.** On JWM's frame event the host paints the frame as it always did, onto a `PictureRecorder`'s canvas at the layer's size in device pixels, and hands the `Picture` to `MetalLayer.submit`. The render thread (`lotus-render`, a platform thread at the highest priority) waits for a drawable, replays the picture into it, flushes the GPU context and presents. A `Picture` is immutable and holds its own references to the text blobs, images and paths it draws, so caches on the UI thread may evict them meanwhile.
- **Newest first.** `Presenter` keeps one frame waiting: a newer frame replaces it, and the replaced one is closed without being drawn. Frames are numbered as they are submitted and one older than the last drawn is dropped. Laws (`PresenterLawsTest`): every offered frame is closed exactly once, drawn or not; frames are drawn in the order offered, each at most once; once the thread is idle the last frame offered has been drawn; after closing nothing more is drawn.
- **One owner at a time for the GPU.** The Metal device's context, the drawable and the layer's size are used under one lock (`MetalLayer`), by the render thread or by the UI thread for a frame it draws itself. The thread rule of [`java-errors-concurrency`](../../.claude/skills/java-errors-concurrency/SKILL.md) changes with it: the UI thread owns the tree, the runtime state and every recording; the render thread only replays recorded pictures.
- **A new size is drawn at once.** A frame after a resize, or while the user drags the window's edge (`WindowMac.isInLiveResize`), is drawn on the UI thread and presented with the window's transaction (`setPresentsWithTransaction(true)`), so the window and its content change size together. The next frame drawn on the render thread turns the transaction off again, under the lock. Every other frame is presented by its command buffer as soon as the GPU is done, with the display's refresh (`setDisplaySyncEnabled(true)`).
- **A window at rest wakes nothing.** JWM's display link stops after 30 ticks with no frame asked for. A frame asked for while it is stopped is sent at once, then the link starts again, so the first frame after rest waits for no tick.
- **What fails on the render thread** is told like any other fault, as a `Fault` of phase `DRAW` with subject `present`, on the UI thread.
- **The render log.** `-Dlotus.renderLog=true` logs, through `Report`, a line per frame drawn (its number, path: `thread`, `ui:resize` or `ui:live-resize`, size, and the milliseconds spent recording, queued, waiting for the lock and for a drawable, drawing and flushing, presenting, in total, and how many frames newer ones replaced), a line per skipped frame, per resize and per change of present mode; JWM's display link logs when it stops and starts (`LayerMetal.setLogging`).
- **The other platforms are unchanged** for now: Direct3D 12, OpenGL and the raster layer still draw on the UI thread, through JWM's own layers. `-Dlotus.renderThread=false` puts macOS back on JWM's `LayerMetalSkija`.

What this changes in JWM (`lotus-jwm`):

| File | Change |
|---|---|
| `native/macos/cc/LayerMetal.mm` | `swapBuffers` presents with the transaction only when `presentsWithTransaction` is on, else through the command buffer; the drawable is taken and presented inside autorelease pools, and a missing drawable is skipped; new natives set `presentsWithTransaction` and `displaySyncEnabled`, open and drain an autorelease pool, and turn the display link's log on |
| `LayerMetal.java` | `nextDrawableTexturePtr` and `swapBuffers` may be called from any thread, one at a time; `setPresentsWithTransaction`, `setDisplaySyncEnabled`, `autoreleasePoolPush`, `autoreleasePoolPop`, `setLogging` |
| `native/macos/cc/WindowMac.mm`, `.hh` | the display link stops after 30 idle ticks and restarts with an immediate frame; `scheduleFrame` sends at most one frame at a time; `_nIsInLiveResize` |
| `WindowMac.java` | `isInLiveResize()` |

Not done here: ProMotion keeps a display at 120 Hz only while frames keep coming, so the first frames of an animation after rest can run at a lower rate; Windows and Linux still draw on the UI thread.
