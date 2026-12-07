# 17. Keyboard

> Vietnamese reader copy: [0017-keyboard.vi.md](0017-keyboard.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted

## Decision

bindings as data on boxes (`onKey("mod-s", msg)`, bubbling from the focused node), focus as a `NodeId` in the runtime, controlled text inputs whose caret, selection and IME composition the runtime owns. macOS conventions first (`mod` = Command, ⌥/⌘ editing keys).

An editor's document (2026-12-07): one editor, under one key, can show several documents in turn, as Lotuspad's composer shows each session's draft. The program names the document with `Editor.document(id)` (kept in `Node.Editor.Assist.document`), and the runtime keeps the name in the editor's undo history (`History.document`). When the name changes (names are compared with `equals`), the runtime starts the editor afresh on the new text (`Interaction.Area.opened`): its undo history empty, no IME composition, the caret at the end and scrolled into view, no column kept for ↑ and ↓. Only the last name is kept, so showing A, then B, then A again starts B afresh and then A afresh: A's history from before B is gone. Focus stays with the editor, since the node is the same, so a switch never moves the keyboard: before this, an editor keyed per document appeared anew and took the keyboard by autofocus, or lost it to the code. An editor that names no document is one document, as before. Law in `EditorDocumentTest.undoNeverCrossesIntoAnotherDocument` (whatever was typed in one document, undo in the other never brings it back, and the first is left as it was), with examples for the focus, the composition and the caret, and for a document shown again keeping its history.
