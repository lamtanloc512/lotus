# 64. Zoomable pictures

> Vietnamese reader copy: [0064-zoomable-pictures.vi.md](0064-zoomable-pictures.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** A picture tab and the agent's file viewer drew a picture fitted to the room it had and no larger than its own size. A large screenshot could not be read at its own size, and a small one could not be made larger.

## Decision

A picture zooms (`Pictures`). It opens fitted. A bar above it gives its size in pixels, Zoom Out and Zoom In, the scale (`Fit` or a percentage), and **Fit** and **100%**. A double press switches between fitted and its own size. Zoomed, it is drawn at that scale of its own size, centred, in a box that scrolls both ways. The scales are fixed steps from 10% to 800% (`Pictures.STEPS`); from fitted, a step goes to 100%, since the view cannot know the fitted scale before layout. The zoom keys (⌘= ⌘− ⌘0, Ctrl elsewhere: `view.zoom-in`, `view.zoom-out`, `view.zoom-reset`) step the shown picture when the active tab is one, and the code size otherwise. The scale is kept by the picture's path in `Workspace.Live.zooms`, not written with the workspace, so the editor's picture tab and the agent's file viewer, where a picture pressed in the chat opens, show the same picture at the same scale. A picture with no scale kept is fitted.

Laws in `PicturesLawsTest` (a step lands on one of the steps; a step in is larger and a step out smaller, except at the ends; a step out undoes a step in); headless in `PicturesTest`.
