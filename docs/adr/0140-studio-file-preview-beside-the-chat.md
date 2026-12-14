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
was read of each (loading, read, failed). `FilePreviews` keeps one per session id in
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
worked out where it is read (`infrastructure.agent.PreviewReader`). It is asked once per open, and
again by the `PreviewsFollowAgent` reaction when the agent edits that file or ends a turn.

**Drawn once, reused while nothing changed.** The panel showing a file is memoized in
`FilePreviewView` on its preview, the session's changes, the look and the settings, each by
identity, so a streamed word hands back the same node and no part of the panel is laid out or drawn
again. Both the file and its diff are read-only editors, which draw only the lines in view; the diff
is one text with its `@@` lines and signs, its added and removed lines on tints. No preview open
costs nothing: the panel draws its Overview as before.

**Commands.** `agent.close-preview`, Close File Preview, closes the shown file and is offered only
while the Agent view shows one; Close Tab (⌘W) closes it too in that case, else closes the editor's
tab. The Overview and Timeline tabs show their pages and keep the files open.

## Consequences

- The diff beside the chat has no old and new line numbers, unlike the conflict dialog's rows: a
  column of a row per line cost a 5000-line change about 2 ms and 1.4 MB a frame.
- `StudioBench.streamedWordsBesideAFile` (`-Dbench=true`) measures a streamed word with a 5000-line
  file shown, as text and as diff, against the Overview; once warm, they cost the same.
- Tests: `FilePreviewLawsTest`, `FilePreviewHandlerTest`, `PreviewReaderTest`,
  `StudioFilePreviewTest` (the chip opens the diff, the tab shows the file read from disk, a streamed
  word builds no panel again, Close File Preview and Close Tab close it, each session keeps its own).
