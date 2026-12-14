# 140. Studio shows a session's files beside its chat

> Vietnamese reader copy: [0140-studio-file-preview-beside-the-chat.vi.md](0140-studio-file-preview-beside-the-chat.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** In Lotus Studio's Agent view, pressing a file the agent changed opened it in the
  editor, which left the conversation. Lotuspad shows such a file in the Agent view's right-hand
  panel, as a tab after the Overview and the Timeline, and has a palette command, Close File
  Preview, that closes it. Lotuspad's preview also drew too much per frame, so a long session lagged.

## Decision

**The state is a value per session.** `domain.agent.FilePreview` holds the open files as tabs (at
most 8; opening one past that closes the one shown least recently), which one is shown, and what
was read of each (loading, read, missing, failed). `FilePreviews` keeps one per session id in
`Agent.previews`; closing a session forgets its own. Laws (`FilePreviewLawsTest`): opening an open
file shows it and adds no tab; the strip keeps its order; closing the shown tab shows the one before
it, or the one after it for the first; closing the last shows the Overview; one session's files never
change another's.

**What opens one.** A changed file's chip under a finished turn opens its diff; the new Open file
button of a tool call on a file opens its text. Both send `FilePreviewMessage.Open`; outside the
Agent view `FilePreviewHandler` opens the file in the editor instead, as the chip did. Opening opens
the right-hand panel. The tab's File and Diff switch shows while the session changed the file; Open
in Editor (and a double press on the tab) shows the Editor view on it.

**Reads are requests, off the UI thread.** `ReadPreview` reads the file as the editor does and, when
the session changed it, diffs it against the text the session started from, so the gutter marks are
worked out where it is read (`infrastructure.agent.PreviewReader`). A file not on disk is
`FilePreview.Missing`, its own state, not a failure: the File mode says "Deleted by the session"
when the session's change deleted it (its text is in the Diff), else that it is no longer on disk. It is asked once per open, and
again by the `PreviewsFollowAgent` reaction when the agent edits that file or ends a turn.

**Drawn once, reused while nothing changed.** The panel showing a file is memoized in
`FilePreviewView` on its preview, the session's changes, the look and the settings, each by
identity, so a streamed word hands back the same node and no part of the panel is laid out or drawn
again. Both the file and its diff are read-only editors, which draw only the lines in view; the diff
is one text with its `@@` lines and, before each line, its number in the old and the new text and its
sign, the numbers faded by `Paints`, its added and removed lines on tints. That text is
`domain.agent.PreviewDiff`, made from the change once and kept by the change's identity
(`FilePreviewView.DIFFS`, 16 entries), so a look or settings change does not diff again; the counts
come from it too, one diff where there were two. No preview open
costs nothing: the panel draws its Overview as before.

**Commands.** `agent.close-preview`, Close File Preview, closes the shown file and is offered only
while the Agent view shows one; Close Tab (⌘W) closes it too in that case, else closes the editor's
tab. The Overview and Timeline tabs show their pages and keep the files open.

## Consequences

- The diff's line numbers are part of its text, not a column of a row per line (which cost a
  5000-line change about 2 ms and 1.4 MB a frame): the read-only editor draws only the lines in
  view, numbers included. Selecting and copying from the diff takes the numbers with the code.
- `StudioBench.streamedWordsBesideAFile` (`-Dbench=true`) measures a streamed word with a 5000-line
  file shown, as text and as diff, against the Overview; once warm, they cost the same.
  With the numbers, a streamed word beside a 5000-line diff allocates the same (4.0 MB a step at 100
  turns, 3.7 MB at 400) and builds no panel.
- Tests: `FilePreviewLawsTest`, `FilePreviewHandlerTest`, `PreviewReaderTest` (a missing file is
  `Missing`), `PreviewDiffLawsTest` (each line's numbers are its old and new numbers, right-aligned;
  the runs cover every line once; the counts are the change's), `StudioFilePreviewTest` (the chip
  opens the diff with its numbers, the tab shows the file read from disk, a deleted file shows as
  deleted, a streamed word builds no panel again, Close File Preview and Close Tab close it, each
  session keeps its own).
