# 7. Window chrome

> Vietnamese reader copy: [0007-window-chrome.vi.md](0007-window-chrome.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

icons are vector data (`lotus.api.Icon`, shown by `Node.Graphic`; the Lucide set in `lotus.kit.Icons`). A program may draw its own title bar (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); the macOS menu bar is data (`lotus.api.Menu`, items press keystrokes) and is installed when the app finishes launching, which is when JWM replaces the bar with its own, and again whenever a window takes focus and the bar is found not to be ours (`MacApp.keepMenus`, `ensureMenus`; the bar's contents are the pure `MenuBar`). AppKit calls the JWM lacks go through the Foreign Function API in `lotus.desktop` (`Objc`, `MacApp`), main thread only.

A drawn bar replaces the system's only on macOS; on Windows and Linux the system's title bar stays above it and moves the window, and `dragWindow()` does nothing there (`MacApp.titlebarPress` returns off macOS). The frame a new window gets is the pure `WindowFrame.of(platform, titlebar)`: on Windows the host gives every window the full system frame (`setTitlebarVisible(true)`, before the content size is set, so the frame is counted in the window's size), because JWM 0.4.25 makes its Win32 window with the style read from a handle that does not exist yet (`WindowWin32::_createInternal`), which leaves out the system menu, the sizing border and the minimize, maximize and close buttons. JWM's Windows library is unchanged ([ADR 0069](0069-our-own-jwm.md)); Linux windows are decorated and resized by the window manager as made.
