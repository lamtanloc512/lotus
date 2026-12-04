# 1. Runtime model

> Vietnamese reader copy: [0001-runtime-model.vi.md](0001-runtime-model.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted
- **Context:** See [`runtime-model.md`](../research/runtime-model.md)

## Decision

- Both handler styles: `S -> S` functions (`Program.simple`) and `Msg` + `update` (`Program.of`).
- Layout: our own flexbox subset in pure Java, in `lotus.core`.
- Renderer: Skia through Skija first, behind the `lotus.render` interface.
