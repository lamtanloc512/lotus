# 56. Attachments in the composer

> Vietnamese reader copy: [0056-composer-attachments.vi.md](0056-composer-attachments.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Decision

a draft's `@file` mentions are drawn as chips above the composer's text (`HarnessView.attached`): a picture shows a
thumbnail of itself, any other file its glyph and name, and a mention of some lines reads `A.java:3-4`. When a chip
shows a thumbnail, the composer hides the image reference from its text field and keeps it in the request sent
to the agent. Editing the message keeps the hidden references attached. A press opens the file (`Harness.OpenFile`: the panel in
the Agent view, a tab in the editor); the X takes the mention, with the space it added, out of the draft
(`Mentions.without`). Mentions are read purely (`Mentions.of`: an `@` that starts the draft or follows a whitespace, a
bare path to the first whitespace or a quoted one, `:12-20` or `#L12` for lines, never overlapping), and a chip is drawn
only for a mention that leads to a file that is there. The picture is read through a `Memo` keyed by its file
(`HarnessView.PICTURES`), since the composer is drawn every frame and a pasted picture does not change under it; the
same `Image` instance reaches the view, which is what lets the renderer decode it once. Laws and examples:
`MentionsTest` (mentions are in order and apart; what a paste writes reads back; taking one out finds the rest where
they were) and `ComposerAttachmentsTest` (a pasted picture shows its thumbnail, a file its name, and dropping a mention
drops its chip).
