# 16. Scrolling

> Vietnamese reader copy: [0016-scrolling.vi.md](0016-scrolling.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

`scrollY(START | END)` on a column; offsets are runtime state in `Interaction` (by `NodeId`), applied after layout and before hit-test and paint, never seen by `view`. `END` follows new content while the user is at the end.
