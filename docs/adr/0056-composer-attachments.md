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

### Suggesting what to mention (2026-12-05)

Typing `@` offers the project's files and folders in a popup on the composer, as wide as it is: up to ten, each with
the icon the folder panel shows, its name with what matches marked (a folder's with a `/`) and its folder dimmed. What
is typed is read purely at the caret (`Mentions.typing`: an `@` at the draft's start or after a whitespace, then no
whitespace up to the caret, or `@"` and no quote nor line break), which the composer reports (`Harness.Caret`). The
files come from the project's index (`Workbench.index`), never the disk. `Suggestions.find` keeps the paths that hold
the query's characters in order, as Go to File does. It ranks first a path that starts with the query, then a name
that starts with it, contains it or has its characters in order, then the shorter path. It scans at most twice the
index's limit and keeps the best ten in a small sorted array. A project of more than 5,000 files is matched on a
virtual thread (`Harness.Suggested`), and an answer to an older query is dropped. With nothing typed, the files open in
tabs come first. The matches are kept in the state (`Suggestions.State`), so the view only reads them. A file typed
whole is not offered again, so Enter sends it.

↑ and ↓ choose, going round; Enter or Tab takes; Escape closes the popup with the draft as it is, until the caret
leaves what was typed; a press takes a row, and the hover shows it. While the popup shows, the composer captures those
keys, so Enter does not send and the arrows do not go through the history. Taking a file puts `@path ` in place of what
was typed (`Mentions.take`, quoted as `Harness.mention` quotes a path with spaces), so it becomes a chip; the caret goes
after it (`Editor.select`, once per take). Taking a folder writes `@folder/` and keeps the popup open on what is in it.
The `/` commands use the same popup and keys: the command typed whole is offered first, Tab writes it with a space for
its arguments, and Enter runs it.

Laws and examples: `MentionTypingLawsTest` (what is typed starts at an `@` and holds no whitespace unless quoted;
taking a file leaves a mention of exactly that path and the draft around it as it was; taking a folder asks for what is
in it), `SuggestionsTest` (every pick matches, never more than asked, the open files first, an older answer dropped,
reading again gives the same state) and `MentionPopupTest` (the keys, the press, folders, quoting, and Enter that does
not send while the popup shows). `LongBench frames`, two runs on each revision on macOS Apple Silicon (medians):
at 500 items, view 1.55 and 1.54 → 1.36 and 1.45 ms, layout 0.41 and 0.37 → 0.27 and 0.32 ms; at 2,000 items, view
1.74 and 1.60 → 1.91 and 1.47 ms, layout 0.36 and 0.36 → 0.48 and 0.43 ms (237 → 242 KB a call). Update stays at 0.05
to 0.06 ms. The new revision places one box more (357 and 361): the column that holds the popup and the composer.

### A file's mention stays where it was written (2026-12-08)

A file's mention was a chip above the text and stayed in the text as `@path` too, so it showed twice, and moving it
above the text broke the sentence it was in and the order the mentions were written in. Now only a picture is a chip
above the text (its reference hidden, as before). A file's mention stays where it was written and is drawn as a chip in
the text: the composer lays a paint over it (`Paints`, in the primary colour on a tint of it), and an editor draws a
paint whose style has a background as a pill behind its text, as it draws an inlay's (`Editors`, the `pills` of
`Interaction.EditorView`). A mention of no file is plain text. In a sent request's bubble the mention stays in place
too, drawn as a link that opens the file (`HarnessView.words`, a span between backticks that is one mention, through
`MarkdownView.flow`). Tests: `InlayEditorTest.aPaintWithABackgroundHasAPillBehindItsTextAndOneWithoutHasNone`,
`ComposerAttachmentsTest` (a picture above and a file in the text, the mentions in the order written, a mention of no
file is no chip, the bubble keeps the mention where it was), `MentionPopupTest.aPathWithSpacesIsQuotedAndShowsAsAChip`.
