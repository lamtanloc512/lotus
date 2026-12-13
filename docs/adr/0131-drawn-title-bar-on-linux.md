# 131. A drawn title bar on Linux replaces the window manager's

> Vietnamese reader copy: [0131-drawn-title-bar-on-linux.vi.md](0131-drawn-title-bar-on-linux.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-12
- **Status:** Accepted
- **Context:** A drawn bar filled the window only on macOS; on Linux the window manager decorated
  the window and the program's own bar sat below the system's — wrapped by a title bar that was not
  part of the app, over which the pointer took the compositor's cursor and size (ADR 0130). Windows
  already had the drawn form: no caption, the program draws the buttons itself.

## Decision

**`DRAWN` means the same on Linux as on Windows.** `WindowFrame.of(LINUX, DRAWN)` is
`FULL_SIZE_CONTENT`: the host hides the decorations (`WindowX11.setTitlebarVisible(false)`, the
`_MOTIF_WM_HINTS` JWM already spoke) before the window shows, the content reaches the top edge, and
the program draws the caption buttons (minimize, maximize, close) in its bar —
`Titlebar.caption(Platform)` is now "a drawn bar, not on macOS". `SYSTEM` on Linux is unchanged.

**The bar drags by the client's own hand.** A press on the drawn bar reaches the host as
`MoveWindow`; on Linux the host now asks JWM (`WindowX11.moveWithPointer`): one click grabs the
pointer and the window follows it (`XMoveWindow` per motion), two toggle the maximized state by
`_NET_WM_STATE`. The window is override-redirect, so the window manager neither moves it on
`_NET_WM_MOVERESIZE` nor gives it resize borders; the same grab resizes it from any edge (the
pointer shows the resize cursor there), which a decorated window never needed. While the grab
holds, configure events only record the size and place, and Java relayouts and repaints at most
twenty times a second (the compositor does not stretch an override-redirect buffer along, so the
content would otherwise stay at its old size in a corner), and once more when the button goes up.
macOS and Windows keep their paths.

**Lotus Studio takes it; Lotuspad does not yet.** Studio asks `DRAWN` on macOS and Linux (its bar
carries the caption buttons on Linux, asking `WindowControl` of infrastructure, which runs them on
the UI thread through the host). Lotuspad asks `SYSTEM` on Linux explicitly, so its window is as it
was: the window manager's bar above its own. Nothing else changes.

## Consequences

- On Linux a drawn window has no system buttons, title or menu: the program's bar is the whole top.
  A program that asks `DRAWN` there and draws no caption buttons gives the user no way to close,
  minimize or maximize by mouse — the laws of `WindowFrame` say which programs those are.
- The pointer over the top of the window is the window's own throughout, at the desktop's cursor
  size (ADR 0130); there is no compositor strip with another size.
- Resizing an undecorated window is the client's own, from a strip at each edge; there are no
  window-manager borders to widen it by, and the strip is where the resize cursors show.
