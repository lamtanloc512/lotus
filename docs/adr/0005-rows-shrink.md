# 5. Rows shrink

> Vietnamese reader copy: [0005-rows-shrink.vi.md](0005-rows-shrink.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

Rows shrink overflowing children like CSS `flex-shrink: 1`, never below min-content. A child with a give-up rank (`giveUp(n)`) gives its width back before the rest, highest rank first, and goes to nothing if it must; a text with `keepEnd()` is cut at its start behind an ellipsis. Lotuspad's status bar uses both (see Status bar, 2026-12-04).
