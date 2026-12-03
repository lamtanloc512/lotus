# Git in Lotuspad

> Vietnamese reader copy: [git.vi.md](git.vi.md).

Task 4.1 of the Lotuspad plan: how Lotuspad talks to git, and the types the git tasks build on. December 2026.

## Decision

Lotuspad runs the **git command line** installed on the machine and reads its machine formats
(`status --porcelain=v2 -z`, `for-each-ref` with NUL fields, `worktree list --porcelain -z`, unified diffs,
`blame --porcelain`). It does not embed JGit.

The parsers and every value are pure, in a new module `lotus-git` (JPMS module `lotus.git`, requires only
`java.base`). The effects sit behind one interface, `GitPort`, called from commands like `LanguagePort`
and `AgentPort`.

## Evidence

Measured on this machine (macOS, arm64, JDK 25.0.5.1) on 2026-12-02. JGit is 7.8.1.202611041320-r, the
latest release on Maven Central, run from a scratch probe outside the repository.

| Question | git command line | JGit 7.8.1 |
|---|---|---|
| Size added to `Lotuspad.app` | 0 bytes | 4.1 MB (`org.eclipse.jgit` 3.45 MB, commons-codec 0.42 MB, JavaEWAH 0.17 MB, slf4j-api 0.07 MB). SSH for fetch and push adds `org.eclipse.jgit.ssh.apache` 0.30 MB and `sshd-osgi` 1.92 MB, so 6.3 MB |
| JPMS | not a dependency | `Automatic-Module-Name: org.eclipse.jgit`, no `module-info`. It would not block anything: `lotus-pad` and `lotus-agent` have no `module-info` and run on the class path. `lotus.git` could no longer require only `java.base` |
| Worktrees | `git worktree add`, `list`, `remove`, `lock` | Opens a linked worktree: the probe read this worktree's branch and status through `.git/worktrees/git-port` and `commondir`. There is no command to add, list or remove one (no `WorktreeCommand` among the `*Command` classes of `org.eclipse.jgit.api`). Task 4.10 needs exactly that |
| Status, 50,055 tracked and 20,910 untracked files (`~/Tools/unstopable`) | 0.28 s per run, a new process each time (`-uall`, 3 runs) | 1.64 s on the first call in a fresh JVM, then 0.46 to 0.51 s |
| Status, this worktree | 23 ms median of 10 runs | 3.07 s on the first call, then 13 to 15 ms |
| Cost of one call | 9 ms median for Homebrew git 2.55, 14 to 18 ms through Apple's `/usr/bin/git` (`rev-parse HEAD`, 10 runs). `show`, `blame` and `diff` of one file: 20 to 24 ms | none |
| Large repository features | `core.fsmonitor`, `core.untrackedCache`, sparse checkout, as the user configured them | no string `fsmonitor` or `untrackedCache` in the jar: it walks the whole tree each time |
| Credentials for fetch and push | the user's own helpers and agents: here `osxkeychain` and Git Credential Manager, and `ssh-agent` | no `credential.helper` support (the string is not in the jar). Only `.netrc` and providers we would write; SSH through Apache MINA, with its own key handling |
| Git not installed | git features are off; see below | everything works |
| Same view as the user's terminal and the agent | yes: same config, hooks, filters, LFS, signing | its own implementation of each, where it has one |

Format facts from git's release notes (`RelNotes` shipped with Homebrew git): porcelain v2 status came in
2.11, `--no-optional-locks` in 2.15, `worktree list -z` in 2.36. So Lotuspad needs **git 2.36 or later**.
Apple's git on this machine is 2.54 (Apple Git-157).

JGit wins only when git is missing. That case is real on a fresh Mac, but the fix (install the command line
tools) is one dialog, and every coding agent Lotuspad hosts runs the git command line anyway. JGit loses on
the things task 4.10 and later fetch and push need (worktrees, the user's credentials), on speed in large
repositories, and on 4 to 6 MB.

Not pursued: libgit2 through the Foreign Function API. It ships a native library for each platform and, like
JGit, does not run the user's credential helpers or hooks. Nothing above favours it over the command line.

## Where the code lives

`lotus-git`, a new module, because both callers need it. `lotus-pad` will use it for every git task, and
`lotus-agent` already runs git (`Codex.committed`, `git show HEAD:path`). Putting `Git` in `lotus-pad` would
leave that call unable to move, since `lotus-pad` depends on `lotus-agent` and not the other way.

The module has no dependency. Its test suite holds the laws and a spike (below). Nobody depends on it yet;
task 4.2 adds it to `lotus-pad` and `lotus-agent`.

## The types

All values are records or enums, immutable, checked in their constructors. Paths are relative to the
working tree's root with `/`, as git prints them with `-z` (never quoted).

### `Git` (pure)

| Type | What it is |
|---|---|
| `Status(Head head, List<Entry> entries)` | the working tree's state, from `git status --porcelain=v2 -z --branch` |
| `Head(oid, branch, upstream, ahead, behind)` | `""` for no commit yet, detached, no upstream; ahead and behind are 0 without an upstream |
| `Entry`, sealed: `Changed(path, index, worktree)`, `Renamed(path, from, index, worktree)`, `Unmerged(path, conflict)`, `Untracked(path)`, `Ignored(path)` | one record per porcelain line kind (`1`, `2`, `u`, `?`, `!`). `staged()` and `unstaged()` say which list of the commit panel it goes in |
| `Change` (`.MTADRC`), `Conflict` (`DD AU UD UA DU AA UU`) | the status letters, so an impossible pair cannot be built |
| `Tint` and `tints(Status)` | the folder panel's colour for each path, and for each folder the most urgent tint below it |
| `Branch(ref, oid, current, upstream, ahead, behind, gone)` | from `for-each-ref`; `name()` and `remote()` |
| `Worktree(path, oid, branch, bare, locked)` | from `worktree list --porcelain -z`; replaces `Projects.Worktree` and `Projects.parse` |
| `Rev`, sealed: `Index`, `Ref(name)`, with `Rev.HEAD` and `Rev.INDEX` | which version of a file to read |
| `Compare` (`UNSTAGED`, `STAGED`, `HEAD`) | which two versions a diff compares |
| `Commit(oid, author, email, time, summary)` | a line's commit in blame; `uncommitted()` for the all-zero id |
| `Remote(name, url)`, `origin(remotes)` | a remote and the address it fetches from, from `git remote -v`; `origin` is the one named `origin`, else the first |
| `Git.Args` | the exact arguments whose output each parser reads (`STATUS`, `BRANCHES`, `WORKTREES`, `REMOTES`, `show`, `diff`, `blame`, `history`), so a format and its parser change in one place |
| `Permalink` | a link to lines of a file on the repository's web host, built from a remote's address, a commit, a path and lines; see below |

Functions: `status`, `branches`, `worktrees`, `blame`, `remotes` and `history` read git's output and throw
`IllegalArgumentException` naming the record they cannot read. `render`, `renderBranches`,
`renderWorktrees`, `renderBlame`, `renderRemotes` and `renderHistory` print the same formats back, for the
laws and for a scripted port in tests.

`Git.history` reads `git log -z --max-count=100 --format=%H%x00%an%x00%ae%x00%at%x00%s -- path`: five
NUL-separated fields to a commit, and a NUL after each commit too, so the output is `5n + 1` fields with the
last one empty. The commit is the same `Commit` blame uses (author time). `Git.HISTORY_LIMIT` (100) is the
bound; a file is followed by its name only, so history before a rename is not in it. `Git.remotes` reads the
`(fetch)` lines of `git remote -v`, which print the address with any `url.*.insteadOf` applied.

### `Permalink` (pure)

`Permalink.of(remote, commit, path, first, last)` gives the link or nothing; `Permalink.host(remote)` says
which site an address is on, so a caller can say why there is no link. The address is read in the forms git
takes (`https`, `http`, `ssh`, `git`, and the short `user@host:owner/repo`), with or without `.git`, a user
name or token (never copied) and a port (kept for `http` and `https`, dropped for ssh). The result is `https`
unless the address is `http` on a host that is not one of the three public ones. The path is percent-encoded
byte by byte (everything but `A-Za-z0-9-._~` and the slashes between segments), so the link is a valid URL
whatever the file is called. Where each site puts lines (written in the class's Javadoc too):

| Site | Hosts | Link |
|---|---|---|
| GitHub | `github.com`, first label `github` | `https://host/owner/repo/blob/COMMIT/path#L12-L20`, one line `#L12` |
| GitLab | `gitlab.com`, first label `gitlab` | `https://host/group/sub/project/-/blob/COMMIT/path#L12-20`, one line `#L12` |
| Bitbucket Cloud | `bitbucket.org` | `https://bitbucket.org/workspace/repo/src/COMMIT/path#lines-12:20`, one line `#lines-12` |

Any other host gives nothing: Bitbucket Server and Gitea use other forms and are not built.

`Permalink.pullRequest(remote, branch)` (task 4.11) is the page that opens a pull request from a branch:
GitHub `https://host/owner/repo/compare/BRANCH?expand=1`, GitLab
`https://host/group/project/-/merge_requests/new?merge_request%5Bsource_branch%5D=BRANCH`, Bitbucket
`https://bitbucket.org/workspace/repo/pull-requests/new?source=BRANCH` (the branch encoded, its slashes too on
the two that take it as a query). A blank branch, or one git would refuse, gives nothing. Law: the page names the
branch.

### `Patch` (pure)

`Patch(List<Hunk> hunks, boolean binary)` is one file's changes. `Hunk(oldStart, newStart, List<Line>
lines)` numbers itself as the `@@` header does, and its counts come from its lines, so they cannot disagree.
`Line(kind, text, newline)` keeps `\ No newline at end of file`, so a staged hunk is exact.

- `Patch.parse(diff)` reads a unified diff of one file.
- `patch.render(path)` prints it as git does, quoting the path where git would; `git apply --cached` takes
  it (the spike checks this). That is how a single hunk is staged.
- `patch.apply(text)` applies it exactly, or returns nothing. That reverts a hunk in the buffer.
- `Patch.of(script, context)` builds hunks from a full-file line diff, the shape `lotus.agent.Diff.lines`
  already produces. The gutter needs it to diff the buffer against its base text in the process.

### `Gutter` (pure)

`Mark(from, to, kind)` marks buffer lines (0-based, `to` excluded) as `ADDED` or `MODIFIED`, or is a
`REMOVED` point between two lines. `Gutter.marks(patch)` maps hunks to marks, one per run of changes.
`Gutter.follow(marks, edit)` moves the marks with a line edit (`Edit(from, to, lines)`, or
`Edit.between(before, after)`), so they stay on the right lines between two diffs.

### `GitPort` (effects)

```java
public interface GitPort {
    boolean available();
    Optional<Path> root(Path folder) throws IOException;
    Git.Status status(Path root) throws IOException;
    List<Git.Branch> branches(Path root) throws IOException;
    List<Git.Worktree> worktrees(Path root) throws IOException;
    Optional<String> show(Path root, Git.Rev rev, String path) throws IOException;
    Patch diff(Path root, Git.Compare compare, String path, int context) throws IOException;
    List<Git.Commit> blame(Path root, String path, String text) throws IOException;
    List<Git.Remote> remotes(Path root) throws IOException;
    List<Git.Commit> history(Path root, String path) throws IOException;   // newest first, at most Git.HISTORY_LIMIT
    void stage(Path root, List<String> paths) throws IOException;
    void unstage(Path root, List<String> paths) throws IOException;
    void apply(Path root, String path, Patch patch, Apply how) throws IOException;   // STAGE, UNSTAGE, DISCARD
    String commit(Path root, String message, boolean amend) throws IOException;
    void switchTo(Path root, String branch, boolean create) throws IOException;
    void push(Path root, String remote, String branch) throws IOException;   // --set-upstream, never asks
    void addWorktree(Path root, Path at, String branch, String base) throws IOException;
    void removeWorktree(Path root, Path at, boolean force) throws IOException;
    GitPort NONE = ...;   // not available, no repository anywhere
}
```

Every method may block, so views reach it only through commands, as they reach `LanguagePort`. Failures
are a `GitException` (an `IOException`) whose message is git's own, which `Cmd.perform` turns into a
`Result` error for a toast:

```java
Cmd.perform(() -> env.git().status(root), r -> new GitRead(root, r))
```

## Laws

Each is an `@Property` test in `lotus-git/src/test/java/lotus/git`.

| Law | Test |
|---|---|
| `status(render(s)) == s`, and the same for branches, worktrees, blame, remotes and history | `GitLawsTest` |
| `origin(remotes)` is the remote named `origin`, else the first, else nothing | `GitLawsTest` |
| A permalink is a valid URL for any path, its path decodes back to the repository's path, the commit and the file's path, its fragment names exactly the lines, and every form of one address gives one link | `PermalinkLawsTest` |
| `Tint.combine` is associative with `CLEAN` as identity; a folder's tint combines everything below it | `GitLawsTest` |
| `Patch.parse(p.render(path)) == p`, for paths with spaces, quotes, backslashes and non-ASCII | `PatchLawsTest` |
| `Patch.of(script, c)`: hunks ordered, never overlapping, inside both texts, every change in a hunk, the context git would give; `of(script, c).apply(old) == new` | `PatchLawsTest` |
| Marks are ordered, inside the buffer, with an unmarked line between two; `ADDED` and `MODIFIED` cover exactly the added lines | `GutterLawsTest` |
| `follow` keeps marks above an edit, shifts those below by its line delta, marks every line it wrote, keeps the laws above; a no-op edit changes nothing | `GutterLawsTest` |

`GitCliSpikeTest` is a spike, not the port. It runs the installed git on a scratch repository: a commit
ahead of its upstream, a branch whose upstream is gone, a locked linked worktree with a space in its path, a
staged rename, a file that differs in HEAD, the index and on disk, and an untracked file. It checks that
every `Git.Args` command parses to what is there, from the main checkout and from inside the linked worktree.
A 40-try property diffs generated texts with `git diff --no-index` and applies the parsed patch. Git accepts
the output of `Patch.render` with `git apply --cached`. It skips when git does not run.

## Notes for task 4.2, the port

- **Finding git.** An app started from the Dock gets a short `PATH`, so use the login shell's `PATH`, as
  `LspClients.searchPath` already does, then `/opt/homebrew/bin`, `/usr/local/bin`, `/usr/bin`. On macOS,
  `/usr/bin/git` is a stub when the command line tools are missing, and running it opens Apple's install
  dialog. Check `xcode-select -p` before using it. This machine has the tools installed, so that dialog was
  not seen here. Run `git --version` once and require 2.36.
- **Git missing or too old.** `available()` is false. The git panel, gutter marks and tree tints stay
  hidden, and one toast says how to install git (`xcode-select --install` or Homebrew on macOS, Git for
  Windows, the distribution's package on Linux). Nothing else changes.
- **Git prints real paths.** It resolves symbolic links: a temporary folder `/var/folders/...` on macOS comes
  back as `/private/var/folders/...` from `worktree list` and `rev-parse --show-toplevel`. Compare those
  paths with `Path.toRealPath()` of the folder. `HarnessTest.projectsShowBranchesAndWorktreesOpen` fails on
  this machine on `main` too (line 488), probably for this reason; not checked further.
- **Reads take no lock.** Every read in `Git.Args` passes `--no-optional-locks`, so a status refresh never
  holds `index.lock` while the user or an agent runs git.
- **Writes are serialized per repository** (per common git dir, so a worktree and its main checkout share
  one lock): two quick clicks on Stage and Commit must not race for `index.lock`.
- **Environment.** `GIT_TERMINAL_PROMPT=0`, so git never waits on a terminal that is not there. Standard
  input is closed except for `blame`, which reads the buffer from it. A timeout on every call (10 s for
  reads, as `Pad.Shell.git` has today).
- **Credentials**, when fetch and push come: the command line uses the user's helpers and `ssh-agent` as
  is. A prompt that needs the user (a passphrase, a first login) needs `GIT_ASKPASS` pointing at a small
  helper that asks through Lotuspad. That is a later task.

## The engine (task 4.2)

`lotus.git.GitCli` implements `GitPort` on the command line. It is an OOP shell: a value of four fields (the
program, the time limit, the output limit, extra environment), no parsed state. Each read is one run of git with
the arguments of `Git.Args`, then one pure parser. `GitCli.onPath()` finds git on the `PATH`, then in
`/opt/homebrew/bin`, `/usr/local/bin` and `/usr/bin`; `GitCli.at(path)` takes a path (the login shell's `PATH` is
`lotus-pad`'s to read, since this module has no dependency). `withTimeout`, `withMaxOutput` and `withEnvironment`
return another engine.

- **Running a command.** Working directory is the root. The environment is the caller's without `GIT_DIR`,
  `GIT_WORK_TREE`, `GIT_INDEX_FILE`, the object directory variables, `GIT_EXTERNAL_DIFF`, `GIT_ASKPASS`,
  `SSH_ASKPASS`, `LANGUAGE` and `GIT_TRACE*`, plus `LC_ALL=C`, `GIT_TERMINAL_PROMPT=0`, `GCM_INTERACTIVE=never`,
  `SSH_ASKPASS_REQUIRE=never`, `GIT_EDITOR=false`, `GIT_SEQUENCE_EDITOR=false`, `GIT_MERGE_AUTOEDIT=no`,
  `GIT_PAGER=cat`, `PAGER=cat`, `GIT_OPTIONAL_LOCKS=0` and `GIT_LITERAL_PATHSPECS=1` (a file named `a*.txt` is not
  a glob), then the caller's extras, which win. Every command starts with `-c color.ui=false -c
  core.quotePath=false`. Standard input is closed at once (blame writes the buffer). Output and error are read by
  one virtual thread each, so a full pipe cannot block git.
- **Bytes.** UTF-8, an invalid byte becomes U+FFFD. Paths from `status` therefore survive only when they are
  UTF-8, which git on macOS and Windows always has; a Latin-1 name on Linux comes out wrong. Output is limited to
  64 MiB (the call fails, git is destroyed); error text keeps its first 64 KiB.
- **Time and cancellation.** 10 s per command, counted until git exits. Then git and what it started are destroyed
  (`ProcessHandle.descendants()`, since a filter or hook would hold the pipes open) and the call fails with
  "git ... took longer than 10.0 s and was stopped". A thread interrupted while it waits destroys the process,
  keeps its interrupt flag and fails with "was cancelled": that is how a latest-wins command cancels a read.
- **Several at once.** Any thread, any number of calls: each is its own process, and the reads take no lock. There
  is no limit on how many run together (a command that wants one gives it).
- **Exits.** Zero is an answer. Any other exit is a `GitException` with git's own message (the error text, or
  "git ... failed (exit n)" when it printed none), except where it is an answer, and then a second question to git
  says so, not the message: `root` is nothing outside a repository (exit 128 with "not a git repository" or "must
  be run in a work tree"; "dubious ownership" is a failure); `show` is nothing when `cat-file --batch-check`
  answers "missing" or a type other than blob (a folder, a submodule), so a missing path, an unknown revision, no
  commit yet and a conflicted index entry are all nothing, and a real failure still throws; `diff` against HEAD
  before the first commit compares the empty tree (`hash-object -t tree`) with the working tree, and outside a
  repository git diff would compare two files, so a failed diff first asks `rev-parse --git-dir` and fails with
  that message; `blame` of a file not in HEAD is one uncommitted commit per line of the buffer ("Not Committed
  Yet", all-zero id, as git names it). A parser that rejects what git printed is a failure naming the record. A
  call outside a folder that exists is "Not a folder: ...". A git that cannot start is `GitException.notInstalled()`
  with the message `GitPort.NONE` uses.
- **Available.** `git --version` is 2.36 or later; for `/usr/bin/git` on macOS `xcode-select -p` must succeed
  first, so the stub that opens Apple's dialog is never run. Not cached: it asks each time (about 10 ms).
- **Writes** (task 4.4). Each runs the arguments of `Git.Args` (`stage`: `add -A`; `unstage`: `restore --staged`,
  or `rm --cached` before the first commit; `apply`: `apply --cached [-R]` or `apply -R` with the patch on standard
  input; `commit --cleanup=strip -F -` with the message on standard input, or `commit --amend --no-edit` for an
  amend with a blank message; `switch [-c]`; `worktree add --lock -b` and `worktree remove`), holding a lock per
  repository: per common git folder (`rev-parse --git-common-dir`), so a linked worktree and its main checkout
  never race for `index.lock`. Hooks run as the user configured them; no editor ever opens. A branch name that git
  would read as an option or a range is refused before git runs.
- **Changed after the spike.** `Args.diff` also passes `--no-textconv`: a textconv driver would print a diff of
  something `show` does not return, and the patch would not apply to the text.

## The git panel (task 4.4)

The sidebar of the editor has two pages, Files and Git, switched in its header (the Git switch counts the changes;
the palette has Show Git Panel). `lotus.pad.GitPanel` is the page: a pure model (`GitPanel.State` in
`Projects.State`: shown, the message, amend, busy, the new branch's name while its field is open) and update, git
in commands. It reads no status of its own: it lists `Changes.State.repo`, the status the folder tints already
use, and asks it again after each change (`Changes.refresh`), so the panel, the tints and the gutter agree.

- **Groups.** `GitPanel.lists(status)`: merge conflicts, staged changes (the entries whose `staged()`), changes
  (`unstaged()`, untracked files included). A file changed on both sides is in both; ignored files are in none.
  Each row shows the file's icon, name, folder (cut at its start), git's letter for that side, and a button that
  moves it across; each group's title has a count and a button for all of it.
- **A file's diff.** Pressing a row opens `GitPanel.Diff`, a dialog of the file's hunks on that side
  (`diff(root, STAGED | UNSTAGED, path, 3)`). Each hunk is staged or unstaged (`GitPanel.hunk` is it alone, for
  `apply`), or discarded, which takes a second press on "Discard for good". The dialog reads the file again after
  each change and closes when nothing is left on its side. An untracked file or a conflict opens in the editor.
- **Commit.** A multi-line message (it takes focus when the panel opens), ⌘↩ or the button. `GitPanel.canCommit`:
  something staged and a message, or Amend on a repository with a commit (a blank message keeps the last one), no
  conflict, no commit running. Success clears the message and says "Committed <id>"; a failure (a hook that says
  no) keeps the message and shows git's words.
- **Branches.** The branch row opens a menu read when it opens (`Menus.Branches`): local branches with the current
  one checked and how far each is ahead or behind, remote branches without a local one (`git switch` makes the
  local branch that tracks it), and New Branch…, a field under the row (`GitPanel.validBranch` refuses the names
  git's own check refuses most often).

Laws (`GitPanelLawsTest`): the groups list every entry but ignored ones, staged exactly the staged and changes
exactly the unstaged; a name the panel takes is an argument `Git.Args` takes; Commit never runs with nothing to
commit, a blank message (but when amending), a conflict or while busy; one hunk of a patch is that hunk alone.
`GitEndToEndTest` runs it on a real repository: stage, commit from the keyboard, stage one hunk of two, a discard
on the second press, a new branch from the field and back through the menu, and a pre-commit hook that refuses.

## Blame and the diff against HEAD (task 4.5)

`lotus.pad.Blame` puts git beside the caret, as Zed and GitLens do. Its state is `Changes.State.blame`, one
`Blame.Entry` per file (`Asking`, `Known` with a commit per line, or `Failed`), each about one text and one HEAD.

- **The caret's line.** Who last changed it and when, faintly after its text: `Author, 2026-11-30 · subject` (the
  subject cut at 60 characters), or "You, not committed yet" for a line changed in the editor or on disk. It is a
  `Ghost` (task 6.6) at the line's end, so it moves nothing; a predicted rest of the line comes first, and a
  selection hides it.
- **When git is asked.** After each message `Blame.follow` checks the shown file: when its entry is not about the
  text and HEAD it becomes `Asking` and a `Due` comes 500 ms later; a `Due` for a text typed on since asks nothing.
  It is the buffer's blame (`GitPort.blame` reads the text from its input, `--contents -`), so the lines never drift
  from the text and unsaved lines are not committed. Only a file `Changes` has read (in HEAD or new) is asked:
  nothing outside a repository, for a binary or above 2 million characters. A failure shows nothing.
- **Show Commit for Line** opens the commit that last changed the caret's line in the commit dialog of the file's
  history (`FileGit.OpenCommit`); for a line not committed yet it says so.
- **Compare with HEAD** opens the buffer, saved or not, against the base the gutter already holds
  (`Harness.HeadView`, with the hunks and counts); a file HEAD lacks says so.
- Both are in the text menu, after View File History, and in the palette, with Toggle Line Blame. Settings'
  "Blame the caret's line" (`Prefs.blame`, on by default) turns it off.

Laws (`BlameLawsTest`): the label is one line, the author first, bounded by its subject; the end of a line is on that
line, at a line break or the text's end. `GitEndToEndTest` runs it on a real repository: a committed line names its
author and commit, a changed one is not committed, an edit hides the blame until the text rests, Show Commit for
Line and Compare with HEAD open their dialogs, and the setting turns it off.

## Reviewing a session (task 4.11)

`lotus.pad.Review` is a dialog over a whole session: a pure model (`Review.Open`, a `Harness.Dialog`: the session,
the notes, the note being written, the commit message, what runs, how the last thing went) and update; git and
the model are asked in commands. It opens from Review beside the changed files in the side panel, Review All in
the Changes tab, or Review Session Changes in the palette.

- **Every file.** The session's unreviewed changes, sorted by path, each with its counts, Reject and Accept for
  the whole file, Open, and its hunks with Reject and Accept (the messages of task 3.4, so a rejected hunk leaves
  the file through `Merge.three` as before). At most 4,000 lines are drawn.
- **Comments.** A click on a line (added, removed or unchanged) opens a field under it; Enter keeps the note
  (`Review.Note`: path, line in the new text or, for a removed line, the old, the line quoted, the comment), a click
  on a note edits it, an emptied note goes. One note per line (`Review.saved`). Send gives the agent every note,
  the one being written too, as one request (`Review.request`: by file and line, each `path:line`, the line quoted
  and the comment), through the composer's path, so a busy session queues it; the user's draft stays in the
  composer. The notes live in the dialog: closing it without sending drops them.
- **Commit.** A message, or Suggest: the model writes one from the session's diff (`AgentPort.summarize`, cut at
  12,000 characters, a fence or quotes taken off by `Review.message`). Commit stages only the files the session
  changed that git lists as changed (`Review.paths`: relative to the repository's top, a file inside an untracked
  folder included) and commits them with what was already staged; the user's other changes stay. It is refused
  while the agent works, or when git sees none of the session's files changed. After it, every change of the
  session counts as reviewed and the status is read again.
- **Pull request.** Create Pull Request reads the branch (refused when detached or on `main` or `master`), pushes it
  to `origin` (or the first remote) with `--set-upstream`, and opens `Permalink.pullRequest` in the browser; a
  remote on an unknown site is pushed and the dialog says so.
- How each of these went is a line in the dialog, not a toast, which would cover its buttons; a commit or push
  that ends after the dialog closed says it in a toast.

Laws (`ReviewLawsTest`): the request names every note's place and comment, in order; saving keeps one note per
line, the saved one among them; a commit takes only paths that are both the session's and git's. `ReviewTest` runs
it on a real repository whose `origin` fetches from GitHub's address and pushes to a bare repository: two
comments (one still being written) sent as one request with the draft kept, a suggested message, a commit of the
session's file alone, a pull request refused on `main` and then pushed from a branch with its page opened.

## How each task uses it

| Task | Uses |
|---|---|
| 4.2 status, diff, branches | builds the command line `GitPort`; adds `GitPort git` to `Pad.Env` with `GitPort.NONE` as default; `status`, `branches`, `diff` |
| 4.3 gutter marks, tree status | on opening or saving a file, and when HEAD or the index change: `show(root, Rev.INDEX, path)` for the base text. On each edit: `Gutter.follow` at once in `update`, then a latest-wins command diffs base and buffer (`lotus.agent.Diff.lines` to `Patch.Line`, then `Patch.of(script, 0)` and `Gutter.marks`). The folder panel: `tints(status)` |
| 4.4 stage, commit, switch branch | `status` split by `staged()` and `unstaged()`; `stage` and `unstage` per file; `diff(root, compare, path, 3)` then `apply(.., STAGE / UNSTAGE / DISCARD)` per hunk; `commit`; `branches` and `switchTo` |
| 4.5 blame, diff against HEAD | `blame(root, path, bufferText)`, so unsaved lines show as not committed; the base `show(root, Rev.HEAD, path)` that the gutter already holds, against the buffer |
| 4.10 a worktree per agent session | `addWorktree(root, at, "lotus/<session>", "HEAD")` (locked), the session's agent gets `at` as its root; `worktrees` for the projects panel; `removeWorktree` when the session is closed |
| 4.11 review and commit from a session | the session's own `FileChange`s for the diffs; `root`, `status`, `stage` and `commit` in the session's folder; `remotes` and `push` for the pull request |

The three ad hoc calls move in 4.2, not now:

- `Pad.Shell.git` (any `git args` in a folder) goes away; `Projects.read` calls `GitPort.worktrees`, and
  `Projects.Git`, `Projects.Worktree` and `Projects.parse` give way to `Git.Worktree` and `Git.worktrees`.
- `Codex.committed` (`git show HEAD:path`) calls `GitPort.show(root, Rev.HEAD, path)`.
- `HarnessTest` runs git to build its fixture; it can keep doing that.

## The gutter and the folder tint (task 4.3)

`lotus-pad`'s `Changes` (state in `Projects.State`, port in `Pad.Env.git`). Where it differs from the table above:

- **The base is HEAD**, not the index (the table said `Rev.INDEX`): a bar means "differs from the last commit", and staging a file leaves its bars as they are. The base is read when a file opens (`root` and `show`, two processes), and again for every open file when a status shows HEAD at another commit (a commit, a checkout, a reset).
- **Typing never asks git.** The marks follow each edit through `Gutter.follow`, on the lines without the empty one after a final line break (a line diff has none, so typing on it is an added line, not a changed one). After 300 ms without an edit the exact marks come from `lotus.agent.Diff` into `Patch.of(script, 0)` into `Gutter.marks`, in a command. `lotus.agent.Diff` was not moved into `lotus.git` (open question 1): `lotus-pad` depends on both.
- **A file HEAD lacks** shows every line as added when the status says it is untracked or added (a file in an untracked folder counts), and nothing when it is ignored or the repository has no commit. A file outside a repository, a binary file, a file over 2 million characters, and any failure show nothing and raise nothing.
- **One status per repository**: `git status --ignored` (ignored paths dimmed, not tinting their folder). A pure machine, `Changes.Run` (`IDLE`, `RUNNING`, `AGAIN`), keeps one running and turns a burst of requests into one more run. Asked at launch, when the open folder changes, when the watcher reports a change, and after a save. A failed read keeps the last answer.
- **`.git` is watched.** `FolderWatcher` is not recursive and `Pad.watched` listed only the root, the open folders and the folders of open files, so a commit was invisible. The status now carries `Changes.gitFolders`: `.git` (HEAD, the index and the message are written there) and `.git/refs/heads` (the branch's ref), or for a linked worktree the folder its `.git` file points at. `GitEndToEndTest` shows the watcher reporting staging and a commit.
- **Not seen:** an edit inside a folder the panel shows closed (the watcher is not recursive) does not move the tints until something else asks for a status. Git's own folders are watched by polling on macOS (two seconds), as every folder is.
- **Finding git.** `Lotuspad.git(path)` takes the first `git` in the login shell's `PATH` as `LspClients.searchPath` reads it, else `GitCli.onPath()`; if that git does not run (`available()`: missing, older than 2.36, or the macOS stub without the command line tools, which `rev-parse` would run and so open Apple's dialog) the port is `GitPort.NONE` and Lotuspad shows nothing of git, with no toast. Asked once, at launch.

## The editor's menu (task 4.3 and after)

Lotuspad's right-click menu on text reads git for two items. The model keeps the repository the last status found
(`Changes.Repo`, now with its `origin` remote, read with the status through `GitPort.remotes`; a failing remote
read leaves it empty and never fails the status), so the menu can show **Copy Permalink to Line** and **View File
History** disabled when the file is in no repository or the repository has no remote, without asking git.

- **Copy Permalink to Line** reads git again when chosen, in a command (`FileGit.read`): `root`, `remotes` and
  `status`, so the commit is HEAD as it is now and the file's state (`changed` when the status lists it) is current.
  `Permalink.of` then builds the link. An unknown host, a repository with no remote or no commit, and a file in no
  repository copy nothing and say so; a file with changes not committed gets its link and a notice that the link
  shows the committed lines. The answer is dropped if the text or the selection changed meanwhile.
- **View File History** asks `history(root, path)` and lists the commits in the same bar as Find References
  (`Code.Commits`). A click reads the file at the commit and at its parent (`show(root, Ref(oid), path)` and
  `Ref(oid + "^")`; a file the parent lacks is empty, so a file's first commit is all added) and opens
  `Harness.CommitView`, the agent's diff dialog read-only.

## Open questions

1. Where the line diff lives. `lotus.agent.Diff` (Myers) feeds `Patch.of` for the gutter. Once
   `lotus-agent` depends on `lotus-git`, should `Diff` move into `lotus.git` so there is one line diff?
2. Untracked files in a large repository. `Git.Args.STATUS` keeps git's default (`-unormal`: an untracked
   folder is one entry). The commit panel may want every file (`-uall`), which is 20,910 entries in the
   repository measured above. *Settled by 4.2:* the engine keeps `-unormal`; 4.4 decides whether to ask for more.
3. Ignored files in the folder panel (dimmed, as in VS Code) need `--ignored`, a second status or a flag.
   *Left open by 4.2:* `GitPort.status` never passes `--ignored`; the parser reads `!` records (tested on git's
   real output), so a second method or a flag on the port is 4.3's to add. *Settled by 4.3:* `GitPort.status(root, ignored)`, a default method that is `status(root)` for a port that cannot tell, `--ignored` in `GitCli`.
4. The oldest git Lotuspad supports: 2.36 (for `worktree list -z`), or older with a fallback. *Settled by 4.2:*
   2.36, `available()` is false below it, no fallback.
5. Branch names for agent worktrees (`lotus/<session>`?) and where they go on disk (beside the project, as
   this plan's own worktrees are, or under the app's data folder).
