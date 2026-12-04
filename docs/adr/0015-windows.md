# 15. Windows

> Vietnamese reader copy: [0015-windows.vi.md](0015-windows.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

JWM (JetBrains Window Management) for windows and input, Skia's GPU backends for drawing, in `lotus.desktop`. Headless and windowed hosts run the same `Loop` and `Interaction` machine.
