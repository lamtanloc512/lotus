# 42. Middle button

> Vietnamese reader copy: [0042-middle-button.vi.md](0042-middle-button.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

`Handler.OnMiddlePress` (`box.onMiddlePress(msg)`) sends its message when the middle button (the wheel) goes down on the box; the deepest box with one under the pointer gets it and nothing else reacts (no press, menu, focus or selection). The host reads JWM's `MouseButton.MIDDLE` as `Pointer.MiddleDown`; `Headless.middleClick` presses it in tests; the tree dump says `onMiddlePress`. Every tab in Lotuspad closes with it as with its close button: files (not a pinned one), sessions, the agent panel's file previews and terminals. Laws in `MenuHandlersTest`; `LotuspadTest.theMiddleButtonClosesATab`, `HarnessTest.theMiddleButtonClosesASessionTab`.
