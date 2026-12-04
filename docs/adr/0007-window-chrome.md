# 7. Window chrome

> Vietnamese reader copy: [0007-window-chrome.vi.md](0007-window-chrome.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

icons are vector data (`lotus.api.Icon`, shown by `Node.Graphic`; the Lucide set in `lotus.kit.Icons`). A program may draw its own title bar (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); the macOS menu bar is data (`lotus.api.Menu`, items press keystrokes) and is installed when the app finishes launching, which is when JWM replaces the bar with its own, and again whenever a window takes focus and the bar is found not to be ours (`MacApp.keepMenus`, `ensureMenus`; the bar's contents are the pure `MenuBar`). AppKit calls the JWM lacks go through the Foreign Function API in `lotus.desktop` (`Objc`, `MacApp`), main thread only.
