# 64. Zoomable pictures

> Vietnamese reader copy: [0064-zoomable-pictures.vi.md](0064-zoomable-pictures.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** A picture tab and the agent's file viewer drew a picture fitted to the room it had and no larger than its own size. A large screenshot could not be read at its own size, and a small one could not be made larger.

## Decision

A picture zooms (`Pictures`). It opens fitted. A bar above it gives its size in pixels, Zoom Out and Zoom In, the scale (`Fit` or a percentage), and **Fit** and **100%**. A double press switches between fitted and its own size. Zoomed, it is drawn at that scale of its own size, centred, in a box that scrolls both ways. The scales are fixed steps from 10% to 800% (`Pictures.STEPS`); from fitted, a step goes to 100%, since the view cannot know the fitted scale before layout. The zoom keys (⌘= ⌘− ⌘0, Ctrl elsewhere: `view.zoom-in`, `view.zoom-out`, `view.zoom-reset`) step the shown picture when the active tab is one, and the code size otherwise. The scale is kept by the picture's path in `Workspace.Live.zooms`, not written with the workspace, so the editor's picture tab and the agent's file viewer, where a picture pressed in the chat opens, show the same picture at the same scale. A picture with no scale kept is fitted.

A gesture zooms it smoothly (2026-12-05): a trackpad pinch, or the wheel turned with the command key held (⌘, Ctrl elsewhere). A box takes such a gesture with `Box.onZoom`, which gets a `lotus.api.Pinch`: the factor, the pointer's place in the box and the box's size. The deepest box under the pointer that takes it gets it; an editor's own `onZoom` still steps the code size first. The wheel grows a box by `exp(-dy × Interaction.WHEEL_ZOOM)`. JWM reports the trackpad's fingers but no gesture, so `lotus.desktop.Pinches` tells a pinch from them: with exactly two fingers down, once their gap has changed by more than 6% since they came down, each move sends `Interaction.Pinch` with how much the gap grew, at the pointer; two fingers that keep their gap (a scroll) never pinch. On the picture, the box's size gives the fitted scale (`Pictures.fitted`), so a gesture grows the scale from what is shown (`Pictures.Magnify`), reading the scale kept in the model so that several gestures before a frame add up; it stops at 800%, and zoomed out to the fitted scale or below, the picture fits again (`Pictures.magnified`). The bar's buttons and the keys step from wherever a gesture left it.

Laws in `PicturesLawsTest` (a step lands on one of the steps; a step in is larger and a step out smaller, except at the ends; a step out undoes a step in; a gesture grows by its factor between fitted and the largest scale, and its inverse comes back; a fitted scale never passes the picture's own size), `PinchesTest` (fingers moving apart pinch larger and together smaller; two fingers that keep their gap never pinch; one or three fingers never pinch); headless in `PicturesTest`.

Zoomed, the picture moves with the pointer held down on it (2026-12-05): its scrolling box pans (`box.pans()`, ADR 0016), so it is dragged around like a hand pushing it, as well as scrolled.

A zoomed picture moves freely (2026-12-06): it can be dragged or scrolled past its edges by half the room it is shown in (ADR 0016, `Scrolling.slack`), even along a side where it fits, so any part of it can be brought to the middle.
