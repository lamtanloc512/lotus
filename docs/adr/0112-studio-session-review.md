# 112. Reviewing a session's changes: the session names the files, HEAD against disk draws them

> Vietnamese reader copy: [0112-studio-session-review.vi.md](0112-studio-session-review.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-10
- **Status:** Proposed (step 17 of ADR 0110's roadmap, first slice built)
- **Context:** The agent changes files in the open folder, and the user has to read what it did and
  commit it. Lotuspad keeps that in `Review`, one class of 1,739 lines that reaches git, the model
  and the view from one place. Lotus Studio's layers (ADR 0110) separate those, and the agent's
  session is already a value (ADR 0111). What is missing is where the review's three answers come
  from: which files a session changed, what one file's change looks like, and what a commit takes.

  `infrastructure.agent.AgentPort` reports a run and nothing else; it has no list of files. The
  session does: the engine reports every file it writes as `AgentEvent.FileChanged`, and
  `Session.apply` keeps them in `Session.changes`, each with its text before the session first
  touched it and its text now.

## Decision

**The session names the files; git and the disk draw them; git commits them.** Each is a request
done by a performer, so the panel never does I/O (ADR 0110).

- **The list is the session's `changes`.** `ReviewMessage.Open(session)` takes the paths the session
  recorded, in the order it first changed them, and asks `ReviewRequest.ListChanged(folder, paths)`
  for the ones `git status` still lists. A file the session put back, or one already committed,
  drops out; outside a repository the paths come back as they were and the panel still shows them.
- **A file's diff is its text in HEAD against the file on disk**, built with `LineDiff` and
  `Patch.of`. Not `git diff`: that leaves out a file a session created (no text in the index) or
  deleted (no file), which are the two cases an agent produces most. A file whose two sides come to
  more than 20,000 lines says so instead of being diffed, so one generated file cannot hold the
  panel.
- **A commit stages the chosen paths and commits the index** (`git add` then `git commit`), answers
  the commit's object id, closes the panel, says the commit in the notice and asks the folder's
  status again. It records the whole index, as git does, so anything already staged goes with these
  files; the panel says so.
- **A comment is kept on a hunk or a line and goes with the commit.** Picking a line opens one field
  there: what is typed is a `Review.Comment` (`path`, `spot`, `text`), one per place, blank taking it
  away. The commit then says the message and, under `Reviewed:`, each comment as `path:hunk.line —
  text`, so the review reaches the history without a second store to keep in step.
- **The panel is one value.** `domain.review.Review` holds the files, the one shown, its patch, the
  hunk or line picked in it, the comments, the files chosen for the commit, the message and what
  failed; its laws are in `ReviewLawsTest`. `Studio.review` is `Optional<Review>`, the shape a dialog has there, and
  it is drawn by `ui.review.ReviewView` as files beside the diff with the commit row under them.
  The title bar and the agent's panel each carry the button that opens it.
- **The model reviews the whole session, and may write the message.** Review with the model sends the
  session's changes, for the files git still lists, to the model once, with no tools
  (`ReviewRequest.AskModel`, `AgentPort.summarize`): a unified diff in path order, cut at 12,000
  characters, under the session's title and a request for the problems it sees, most serious first,
  each naming `path:line` (`ReviewPrompts.review`). Its answer, read as Markdown, stands above the
  diff until it is dismissed or asked again; Send to Agent closes the panel, shows the session and
  puts the review in its draft for the user to send (`ReviewPrompts.fix`). The sparkles beside Commit
  ask the same way for a commit message (`ReviewPrompts.message`), which takes the place of what was
  typed, its fence and quotes taken off (`ReviewPrompts.cleaned`). Each is asked once at a time
  (`domain.review.Assist`), and what keeps it from being asked — no folder, no model, no session, no
  file — is said in the panel.

## Consequences

- A file a shell command changed is not in the list: the engine reports edits it makes through its
  own tools, not every byte on disk. The diff still shows disk truth for the files that are listed.
- Copying is kept honest: the review of a session is one value, its diffs are read when asked for,
  and a frame rebuilds only the rows in view.
- The model's review is read once and kept only while the panel is open: it is advice, never
  applied by itself, and goes to the agent only through the draft the user sends. Its laws are in
  `ReviewPromptsLawsTest` (the prompt holds the title and every path while the diff fits, the diff
  never passes the limit, cleaning is idempotent) and `ReviewHandlerTest`; shot
  `studio-review-model`.
- A comment is one line: it is written in a field, not a Markdown editor, and it cannot be edited
  after the commit takes it.
