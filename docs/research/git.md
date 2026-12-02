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
| `Git.Args` | the exact arguments whose output each parser reads (`STATUS`, `BRANCHES`, `WORKTREES`, `show`, `diff`, `blame`), so a format and its parser change in one place |

Functions: `status`, `branches`, `worktrees` and `blame` read git's output and throw
`IllegalArgumentException` naming the record they cannot read. `render`, `renderBranches`,
`renderWorktrees` and `renderBlame` print the same formats back, for the laws and for a scripted port in
tests.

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
    void stage(Path root, List<String> paths) throws IOException;
    void unstage(Path root, List<String> paths) throws IOException;
    void apply(Path root, String path, Patch patch, Apply how) throws IOException;   // STAGE, UNSTAGE, DISCARD
    String commit(Path root, String message, boolean amend) throws IOException;
    void switchTo(Path root, String branch, boolean create) throws IOException;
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
| `status(render(s)) == s`, and the same for branches, worktrees and blame | `GitLawsTest` |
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

## How each task uses it

| Task | Uses |
|---|---|
| 4.2 status, diff, branches | builds the command line `GitPort`; adds `GitPort git` to `Pad.Env` with `GitPort.NONE` as default; `status`, `branches`, `diff` |
| 4.3 gutter marks, tree status | on opening or saving a file, and when HEAD or the index change: `show(root, Rev.INDEX, path)` for the base text. On each edit: `Gutter.follow` at once in `update`, then a latest-wins command diffs base and buffer (`lotus.agent.Diff.lines` to `Patch.Line`, then `Patch.of(script, 0)` and `Gutter.marks`). The folder panel: `tints(status)` |
| 4.4 stage, commit, switch branch | `status` split by `staged()` and `unstaged()`; `stage` and `unstage` per file; `diff(root, compare, path, 3)` then `apply(.., STAGE / UNSTAGE / DISCARD)` per hunk; `commit`; `branches` and `switchTo` |
| 4.5 blame, diff against HEAD | `blame(root, path, bufferText)`, so unsaved lines show as not committed; `diff(root, HEAD, path, 3)` or `show(root, Rev.HEAD, path)` against the buffer |
| 4.10 a worktree per agent session | `addWorktree(root, at, "lotus/<session>", "HEAD")` (locked), the session's agent gets `at` as its root; `worktrees` for the projects panel; `removeWorktree` when the session is closed |
| 4.11 review and commit from a session | `status` and `diff(root, HEAD, path, 3)` in the session's worktree for every changed file; `stage`, `apply` and `commit` there |

The three ad hoc calls move in 4.2, not now:

- `Pad.Shell.git` (any `git args` in a folder) goes away; `Projects.read` calls `GitPort.worktrees`, and
  `Projects.Git`, `Projects.Worktree` and `Projects.parse` give way to `Git.Worktree` and `Git.worktrees`.
- `Codex.committed` (`git show HEAD:path`) calls `GitPort.show(root, Rev.HEAD, path)`.
- `HarnessTest` runs git to build its fixture; it can keep doing that.

## Open questions

1. Where the line diff lives. `lotus.agent.Diff` (Myers) feeds `Patch.of` for the gutter. Once
   `lotus-agent` depends on `lotus-git`, should `Diff` move into `lotus.git` so there is one line diff?
2. Untracked files in a large repository. `Git.Args.STATUS` keeps git's default (`-unormal`: an untracked
   folder is one entry). The commit panel may want every file (`-uall`), which is 20,910 entries in the
   repository measured above.
3. Ignored files in the folder panel (dimmed, as in VS Code) need `--ignored`, a second status or a flag.
4. The oldest git Lotuspad supports: 2.36 (for `worktree list -z`), or older with a fallback.
5. Branch names for agent worktrees (`lotus/<session>`?) and where they go on disk (beside the project, as
   this plan's own worktrees are, or under the app's data folder).
