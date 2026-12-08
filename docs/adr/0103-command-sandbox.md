# 103. A sandbox for the own agent's commands

> Vietnamese reader copy: [0103-command-sandbox.vi.md](0103-command-sandbox.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad's own agent ran `execute` and background commands as the user, with the user's full rights, in every mode. In Auto nothing stood between a model's mistake, or a prompt injected through a file it read, and the user's files and keys. An approved command in Ask or Edits mode was not contained either. The Codex backend already ran in Codex's sandbox; the own agent did not.

## Decision

**An OS sandbox, on by default in every mode.** `lotus.agent.Sandbox` is pure: a `Policy` (writable folders, hidden paths, network on or off) and the arguments that run a command under it.

- **macOS: Seatbelt.** `/usr/bin/sandbox-exec -p <profile>`. The profile:
  1. `(allow default)`;
  2. `(deny file-write*)`;
  3. one `(allow file-write* …)` of `/dev` and the writable folders;
  4. `(deny file-read* file-write* …)` for each hidden folder (`subpath`) or file (`literal`);
  5. with the network off, `(deny network-outbound (remote ip))` and `(deny network-inbound (local ip))`. Local sockets, and so DNS through the system's resolver, stay open.

  A later rule wins, so a secret inside a writable folder stays hidden.
- **Linux: bubblewrap.** `bwrap --ro-bind / / --dev /dev --unshare-pid --proc /proc --die-with-parent`, then:
  - `--bind p p` for each writable folder;
  - `--tmpfs` over each hidden folder and `--ro-bind /dev/null` over each hidden file;
  - `--unshare-net` when the network is off;
  - `--` and the command.
- **What a command may do.**
  - **Read** everywhere but the user's secrets (`Sandbox.secrets`): `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/Library/Keychains`, `~/.local/share/keyrings`, `~/.password-store`, `~/.config/gcloud`, `~/.azure`, `~/.netrc`, `~/.git-credentials`, and Lotuspad's `secrets.json` and `agent.properties` (the API key).
  - **Write** only in the project folder, the `.git` its repository keeps its branches in (`SandboxWrites.gitDir`, so a worktree can commit), `/tmp`, `/var/tmp`, Java's and `$TMPDIR`'s temporary folder, and on macOS that folder's parent (its `C` cache beside `T`). Paths are taken real (`/private/tmp`), as Seatbelt compares them, and only those that exist.
  - **Network** on, unless Settings › Agent › Safety › "Network in the sandbox" is off.
- **Where.** `scope.Sandboxes` is the engine. It finds the machine's sandbox once per process by running it (a trivial profile, or `bwrap … true`), and reads the policy from the disk at each command. `ProjectTools.execute` and `BackgroundTools.start_background` run `Shell.of(command)` through it. Hooks (ADR 0102) and `afterEdit` commands are the user's own and run outside it, as Claude Code's hooks do.
- **The switch.** Settings › Agent › Safety › "Sandbox commands", on by default, in every mode, Auto included (`AgentOptions.sandbox`, `sandboxNetwork`, read at each command, so a change applies to the next one).

**Out of the sandbox only with the user's yes.** A new tool, `execute_outside_sandbox(command, reason, timeout)`, runs a command with the user's full rights.

- It carries an AgentScope ask rule, which comes before the mode in AgentScope's permission order. So it is asked about in every mode, Auto included.
- No rule allows it (`Permissions.allowed` is false for it, `tool:*` and `*` included) and its card offers no "Always allow" (`Permissions.ruleFor` is empty), so `Agents.unasked` never lets the user's allowed commands answer for it.
- Subagents get the same rule.
- The card shows the command and the reason.
- When a sandboxed command fails and its output reads like a refusal (`Sandbox.refused`: "Operation not permitted", "Read-only file system", a host that does not resolve…), its result says the sandbox may have refused it and names the tool. The model asks; the user decides.
- To hooks it is `Bash` with `dangerouslyDisableSandbox: true`, Claude Code's own field.

**No sandbox: said once, run as before.** On Windows, or on Linux without a `bwrap` that runs (not installed, or user namespaces off), commands run as before. The session is told once, with the reason (`AgentEvent.Note` at the session's first request), while the switch is on.

**Laws** (`SandboxLawsTest` and `PermissionsLawsTest`, jqwik):

- no rule allows `execute_outside_sandbox`, and none is offered for it;
- the command runs as given, after the sandbox's arguments;
- bubblewrap binds every writable folder and hides every secret after the binds;
- Seatbelt allows writes only in one rule naming the writable folders, and hides every secret after it;
- the network rule is there exactly when the network is off;
- `NONE` leaves the command as it is.

`SandboxTest` runs a real sandboxed command where the tool exists and skips elsewhere:

- a `touch` in the home folder fails;
- one in the project works;
- `~/.ssh` cannot be listed;
- Auto still asks before `execute_outside_sandbox`, whose `touch` then works.

Left out: a list of extra writable folders. A build that writes its cache under the home folder (`~/.m2`, `~/.gradle`, `~/.npm`, `~/.cache`) fails in the sandbox until the user lets it run outside, or turns the switch off.
