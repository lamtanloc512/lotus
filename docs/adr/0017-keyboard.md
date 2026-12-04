# 17. Keyboard

> Vietnamese reader copy: [0017-keyboard.vi.md](0017-keyboard.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

bindings as data on boxes (`onKey("mod-s", msg)`, bubbling from the focused node), focus as a `NodeId` in the runtime, controlled text inputs whose caret, selection and IME composition the runtime owns. macOS conventions first (`mod` = Command, ⌥/⌘ editing keys).
