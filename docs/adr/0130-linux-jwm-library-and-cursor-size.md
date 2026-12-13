# 130. The Linux library is built here too, and the pointer takes the desktop's size

> Vietnamese reader copy: [0130-linux-jwm-library-and-cursor-size.vi.md](0130-linux-jwm-library-and-cursor-size.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-12
- **Status:** Accepted
- **Context:** ADR 0069 kept JWM's sources here but took the Windows and Linux libraries from the
  published jar, until a change of ours needed one of them. The pointer is that change: the desktop
  environment's cursor size is a request, and a theme need not ship it — Capitaine Cursors begins at
  32 px for a request of 24, so libXcursor hands back the 32 px image. A Wayland compositor scales
  that image to the asked size; XWayland shows an X11 cursor at its pixmap size. The pointer was
  therefore larger over a Lotus window than over the desktop's own windows, whatever Tweaks was set
  to.

## Decision

**Linux builds its library here, as macOS does.** The `linux-native` profile of `lotus-jwm` runs
`native/build-linux.sh` in `process-resources`, after the published library is unpacked, and its
`libjwm_<arch>.so` — compiled from `native/linux` and `native/shared` for the build machine's own
architecture — replaces it in the jar. Windows still takes the published library, unchanged.

**The cursor image is resampled to the size the desktop asked for.** `WindowManagerX11` loads each
system cursor at `XcursorGetDefaultSize` (the session's `Xcursor.size`, which the desktop
environment maintains, behind `XCURSOR_SIZE`) and, when the theme handed back a different size,
resamples it to the asked width — the height keeps the aspect, the hotspot scales with it,
premultiplied bilinear over ARGB pixels. A new window is also created with that arrow: the window
attributes never named a cursor, so the server's own showed until the first shape change. No other
platform changes: macOS and Windows take their cursors from the system, which already honours its
own size.

## Consequences

- Building on Linux now needs a C++ compiler and the X11 and OpenGL development headers
  (`libx11-dev libxrandr-dev libxcursor-dev libxi-dev libgl-dev` on Debian and Ubuntu); the CI and
  release workflows install them. The release's aarch64 Linux runner builds the arm64 library.
- No Java or API change: `MouseCursor` and the desktop host are as they were.
- At the desktop's size of 24 the pointer over a Lotus window is 24 px, as over a Wayland window;
  a theme that ships the asked size is used unresampled.
