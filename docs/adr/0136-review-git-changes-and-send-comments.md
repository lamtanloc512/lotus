# 136. The review opens over git's changes, and its comments go to the agent

> Vietnamese reader copy: [0136-review-git-changes-and-send-comments.vi.md](0136-review-git-changes-and-send-comments.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** Lotus Studio's review (ADR 0112) opened only on the files a session changed, and the
  comments written on its lines went into the commit message alone. A diff opened from the Git page
  or the right panel's Changes, the place one reads a change, offered no way to comment on it, and
  no comment ever reached the agent.

## Decision

**The review opens over what git says is changed** (`ReviewMessage.OpenGit(path)`): every file of
the open folder's repository that git lists, but ignored ones and untracked folders, named relative
to the folder, shown at `path`, for the session shown. The diff dialog's header has Review…, which
closes the dialog and opens it there; the right panel's Changes has Review, at its first file. The
files still changed are asked for as for a session's review; reading, picking, commenting and
committing are the same.

**A comment knows where it is.** Written on a spot of the shown diff, a comment keeps its place,
read from that diff: the new line's number and text (`line 205: var java = …`), a removed line's
old number and text, or a hunk's lines in the new file (`Review.Comment.place`).

**The comments go to the agent.** Beside "n comments go with the commit", Send Comments to Agent
closes the review, shows the session (the review's, else the one shown) beside the code and puts
the comments in its draft, each with its file, place and text (`ReviewPrompts.comments`), for the
user to read and send.

## Consequences

- A review over git's changes lists files the session did not touch; asking the model for its
  review or a message reads only those the session changed, as before.
- Laws: `ReviewPromptsLawsTest` (the draft names each comment's file, place and text; a place is
  the new line, the old for a removed one, or the hunk's lines), `StudioGitTest` (the diff opens
  the review, a comment on line 2 reaches the agent's draft).
