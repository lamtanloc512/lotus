# 146. Every untracked file is an entry of git's status

> Vietnamese reader copy: [0146-every-untracked-file-is-an-entry.vi.md](0146-every-untracked-file-is-an-entry.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** `git status` names an untracked folder as one entry (`? artifacts/`), so the Git
  page showed `artifacts` as one row with a file's picture: it could not be opened, and its files
  could be staged or discarded only all together. The review (ADR 0136) left such folders out.

## Decision

**`Git.Args.STATUS` and `STATUS_WITH_IGNORED` read `--untracked-files=all`**: every untracked file
is an `Untracked` entry of its own, those inside an untracked folder too, so the Git page lists each
(grouped by folder in its tree mode), stages and discards each, and tints the folders that hold
them. An ignored folder stays one entry (`--ignored=matching`), so a `node_modules` that
`.gitignore` names is still not walked.

## Consequences

- An untracked folder that `.gitignore` does not name is walked on every status, as it is by other
  git clients; the status is read off the UI thread, and the Git page's list is windowed.
- The review over git's changes (ADR 0136) now holds the files of untracked folders too.
- Laws: `GitCliTest.anUntrackedFolderListsEachFileItHoldsAndAnIgnoredOneStaysOneEntry`.
- An untracked file's changes are every line added (`Git.Args.untrackedDiff`, `git diff --no-index` against
  `/dev/null`, read when `git diff` of the working tree or of HEAD shows nothing for a path
  `Git.Args.untracked` lists), so the diff dialog shows the new file's text, not "No changes"; a
  new file's whole-file hunk has no Stage Hunk or Discard of its own, the dialog's Stage File and
  Discard File doing that.
