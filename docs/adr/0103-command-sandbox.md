# 103. A sandbox for the own agent's commands

> Vietnamese reader copy: [0103-command-sandbox.vi.md](0103-command-sandbox.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad's own agent ran `execute` and background commands as the user, with the user's full rights, in every mode. In Auto nothing stood between a model's mistake, or a prompt injected through a file it read, and the user's files and keys. An approved command in Ask or Edits mode was not contained either. The Codex backend already ran in Codex's sandbox; the own agent did not.

## Decision

**An OS sandbox, on by default in every mode.** `lotus.agent.Sandbox` is pure: a `Policy` (writable folders, read-only paths inside them, hidden paths, network on or off) and the arguments that run a command under it.

- **macOS: Seatbelt.** `/usr/bin/sandbox-exec -p <profile>`. The profile:
  1. `(allow default)`;
  2. `(deny file-write*)`;
  3. one `(allow file-write* …)` of `/dev` and the writable folders;
  4. one `(deny file-write* …)` of the read-only paths, each a `subpath` or a `literal`;
  5. one `(deny file-write-unlink …)` with a `literal` for each writable folder, so its own entry can be neither removed nor renamed: `rm -rf ~/.npm && ln -s ~/.zshrc ~/.npm` fails at the `rm`, while files inside it are made and removed as before;
  6. `(deny file-read* file-write* …)` for each hidden folder (`subpath`) or file (`literal`);
  7. with the network off, `(deny network-outbound (remote ip))` and `(deny network-inbound (local ip))`. Local sockets, and so DNS through the system's resolver, stay open.

  A later rule wins, so a secret inside a writable folder stays hidden.
- **Linux: bubblewrap.** `bwrap --ro-bind / / --dev /dev --unshare-pid --proc /proc --die-with-parent`, then:
  - `--bind p p` for each writable folder (a mount point, which cannot be removed or renamed);
  - `--ro-bind p p` over each read-only path that exists;
  - `--tmpfs` over each hidden folder and `--ro-bind /dev/null` over each hidden file;
  - `--unshare-net` when the network is off;
  - `--` and the command.
- **What a command may do.**
  - **Read** everywhere but the user's secrets (`Sandbox.secrets`): `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/Library/Keychains`, `~/.local/share/keyrings`, `~/.password-store`, `~/.config/gcloud`, `~/.azure`, `~/.netrc`, `~/.git-credentials`, and Lotuspad's `secrets.json` and `agent.properties` (the API key).
  - **Write** in the project folder, the `.git` its repository keeps its branches in (`git rev-parse --git-common-dir`, so a worktree can commit), `/tmp`, `/var/tmp`, Java's and `$TMPDIR`'s temporary folder, and on macOS that folder's parent (its `C` cache beside `T`).
  - **Write** also in the build and package caches (`Sandbox.caches`, a pure list per platform): `~/.m2`, `~/.gradle`, `~/.sbt`, `~/.ivy2/cache`, `~/.npm`, `~/.pnpm-store`, `~/.local/share/pnpm`, `~/.yarn`, `~/.bun/install/cache`, `~/.cargo/registry`, `~/.cargo/git`, Cargo's lock and index files (`~/.cargo/.package-cache`, `.package-cache-mutate`, `.global-cache`), `~/go/pkg` and `~/.cache` (pip, uv, Go's build cache, node-gyp on Linux); on macOS also `~/Library/Caches` (Go's build cache, pip, Yarn, node-gyp there) and `~/Library/pnpm`. Toolchains (`~/.rustup`, `~/.sdkman`, `~/.cargo/bin`) are only read: building needs them read, not written.
  - **Write** also in the folders the user adds under Settings › Agent › Safety › "Writable folders" (comma separated, `~/` for the home folder; `AgentOptions.sandbox`, a `Sandbox.Options`).
  - **Not write** what Lotuspad or git would run outside the sandbox (`Sandbox.guarded`, kept read-only):
    - the project's `.lotuspad` folder (hooks, MCP servers, language servers, switches) and the project files of `ProjectSettings.TRUSTED` (`.claude/settings.json`, `.claude/settings.local.json`, `.mcp.json`);
    - the repository's `config` and `config.worktree`, its `hooks` folder and the folder `core.hooksPath` names (`git rev-parse --git-path hooks`; `.husky` in a project that uses it), and for a worktree its `commondir`, `gitdir` and `config.worktree` and the project's `.git` file;
    - with no repository, the project's `.git`, so none can be made.

    Objects, refs, the index and the logs stay writable, so `git add` and `git commit` work in the sandbox. A command that writes git's config (`git config`, a branch that tracks a remote) is refused and needs `execute_outside_sandbox`.
  - **Decided once per agent.** The policy is read from the disk and git at the agent's first command and kept for its life, so no command can move what a later one may write. Paths are taken real (`/private/tmp`), as Seatbelt compares them. The project and its repository's folder are kept when they are folders and not links themselves (a folder above them may be one: a project opened through a link). A cache or a folder the user added is kept only when its real path is the path itself and a folder (`Sandbox.settled`): one that is a link, or lies below one, is left out, so `~/.npm` swapped for a link by an earlier command is not writable in the next agent either. On macOS a cache that does not exist yet is allowed by its path, since Seatbelt checks each write's real path; bubblewrap binds only what exists.
  - **No added folder opens a secret.** `Sandbox.allowed` drops every cache or added folder that is a secret, lies inside one or holds one (`~`, `~/Library`, `~/.config`), whatever the user wrote; the secrets are also hidden after every write rule. On macOS a secret that does not exist yet is hidden too, so it cannot be made; bubblewrap can hide only what exists, and the rule that no added folder holds a secret keeps a missing one from being made there.
  - **Network** on, unless Settings › Agent › Safety › "Network in the sandbox" is off.
- **Where.** `scope.Sandboxes` is the engine. It finds the machine's sandbox once per process by running it (a trivial profile, or `bwrap … true`), and decides the policy once per agent. `ProjectTools.execute` and `BackgroundTools.start_background` run `Shell.of(command)` through it. Hooks (ADR 0102) and `afterEdit` commands are the user's own and run outside it, as Claude Code's hooks do.
- **The switch.** Settings › Agent › Safety › "Sandbox commands", on by default, in every mode, Auto included (`AgentOptions.sandbox`: on, the network and the added folders; a change makes the agent again, so it applies to the next command).

**Out of the sandbox only with the user's yes.** A new tool, `execute_outside_sandbox(command, reason, timeout)`, runs a command with the user's full rights.

- It carries an AgentScope ask rule, which comes before the mode in AgentScope's permission order. So it is asked about in every mode, Auto included.
- No rule allows it (`Permissions.allowed` is false for it, `tool:*` and `*` included) and its card offers no "Always allow" (`Permissions.ruleFor` is empty), so `Agents.unasked` never lets the user's allowed commands answer for it.
- Subagents get the same rule.
- The card shows the command and the reason.
- When a sandboxed command fails and its output reads like a refusal (`Sandbox.refused`: "Operation not permitted", "Read-only file system", a host that does not resolve…), its result says the sandbox may have refused it and names the tool. The model asks; the user decides.
- To hooks it is `Bash` with `dangerouslyDisableSandbox: true`, Claude Code's own field. A hook may deny it or ask about it, but its allow counts as no answer (`Agents.decision`): the card still shows, in every mode.

**Lotuspad's own git never runs what the repository names.** `GitCli` starts every command with `-c core.fsmonitor=false`, so the status read on every change on disk runs no monitor program, whatever the repository's config says. Commits, pushes and branch switches from the Git panel run the repository's hooks as git runs them, as the user expects of their own `pre-commit` or `.husky`: the sandbox cannot write those hooks nor point `core.hooksPath` elsewhere, so what runs is what the user put there.

**No sandbox: said once, run as before.** On Windows, or on Linux without a `bwrap` that runs (not installed, or user namespaces off), commands run as before. The session is told once, with the reason (`AgentEvent.Note` at the session's first request), while the switch is on.

**Laws** (`SandboxLawsTest` and `PermissionsLawsTest`, jqwik):

- no rule allows `execute_outside_sandbox`, and none is offered for it;
- the command runs as given, after the sandbox's arguments;
- bubblewrap binds every writable folder and hides every secret after the binds;
- Seatbelt allows writes only in one rule naming the writable folders, and hides every secret after it;
- the network rule is there exactly when the network is off;
- `NONE` leaves the command as it is;
- no folder the user adds, and no cache, is writable when it is, lies inside or holds a secret, and every other one is kept; the Seatbelt profile hides every secret after the folders it allows (for any list near the secrets: each secret, its parents, `~`, what lies inside them);
- the caches hold no secret and lie under the home folder;
- Seatbelt denies writes to every read-only path after the allow, and the removal of every writable folder's own entry; bubblewrap binds every read-only path read-only after the writable binds;
- `settled` never keeps a folder whose real path is elsewhere, and keeps one whose real path is itself;
- `guarded` holds the project's `.lotuspad`, the files of `ProjectSettings.TRUSTED`, the repository's config and hooks and the `core.hooksPath` folder, never the project or the repository's folder itself, and only paths inside them; with no repository, the project's `.git`.

`SandboxTest` runs a real sandboxed command where the tool exists and skips elsewhere:

- a `touch` in the home folder fails;
- one in the project works;
- `~/.ssh` cannot be listed;
- Auto still asks before `execute_outside_sandbox`, whose `touch` then works;
- a cache and a folder the user added can be written, while `~` added by the user stays closed;
- `rm -rf <added folder> && ln -s <a folder in ~> <added folder>`, and the same with a file in `~`, fail at the `rm`, and nothing is written outside;
- a folder the user added that is a link to a folder in `~` is not writable;
- in a repository, `git config core.fsmonitor …`, a write to `.git/hooks/pre-commit`, to `.lotuspad/hooks.json` and to `.mcp.json` are refused, while `git add` and `git commit` work.

`GitCliTest` sets `core.fsmonitor` to a command that leaves a file and checks that status, stage and commit leave none.

Checked on macOS 27 through the agent's own `execute` in Auto, with the profile Lotuspad makes: `mvn -q compile` on a small project that had to download `commons-text` into `~/.m2`, `mvn -q -o dependency:resolve`, `npm install` and `npm ci` on a small package with the network on all ended with exit 0; `touch ~/x` and `ls ~/.ssh` were refused. With the folders of the first version of this ADR (no caches), the same `mvn -q compile` failed: `~/.m2/repository/…: Operation not permitted`.

Left out:
- a cache a tool keeps elsewhere (set by an environment variable, or an uncommon tool) needs its folder added in Settings; a cache made after the agent's first command is writable on Linux only from the next agent;
- on Linux a read-only path that does not exist yet cannot be bound, so a command may make it: a project file it makes is then asked about by the trust record (ADR 0102) before it runs anything, and a `.git` it makes in a folder that had none is read by `GitCli` without a monitor;
- Windows has no sandbox.
