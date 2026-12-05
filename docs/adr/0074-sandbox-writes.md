# 74. Letting a backend's sandbox write .git

> Vietnamese reader copy: [0074-sandbox-writes.vi.md](0074-sandbox-writes.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted

## Context

Codex runs its commands in a sandbox. Lotuspad starts it with `sandbox_mode = "workspace-write"` in Edits and Auto
(`Codex.sandbox`, `CodexServer.sandboxPolicy`), and that sandbox lets Codex write the folder but keeps the repository's
`.git` read-only. A branch, a worktree or a commit then fails with `cannot lock ref … unable to create directory for
.git/refs/heads/…` or `Operation not permitted`. Lotuspad also sets `approval_policy = "never"` in Auto, so Codex has
no way to ask for more and works around it, for example by cloning into `/tmp`. Codex writes a folder only when its
`config.toml` lists it under `[sandbox_workspace_write] writable_roots`. An app-server turn's `sandboxPolicy` replaces
that list, so a turn that does not carry the list drops it.

Claude Code's sandbox, when the user turns it on, refuses `.git/hooks` and `.git/config` and writes only what
`sandbox.filesystem.allowWrite` in `settings.json` adds. Lotuspad's own agent runs commands as the user, without a
sandbox.

## Decision

- **Detect.** A tool result that **failed** and has a line naming `.git` with a refusal (`Operation not permitted`,
  `Read-only file system`, `cannot lock`, `unable to create`, …) is a denied `.git` write
  (`SandboxWrites.deniedGit`). A command that ran is never asked about.
- **Ask in the conversation.** When the session's backend runs commands in a sandbox (`AgentPort.sandboxSettings`:
  Codex's `config.toml`, Claude Code's `settings.json`, none for Lotuspad's own agent), a card under the conversation
  says the agent cannot write the repository's `.git` and offers **Allow** and **Not now** (`HarnessView.gitAsk`). It
  asks once per session and run (`Harness.Layout.gitAsks`). After an answer it does not ask again.
- **Allow writes the backend's own settings.** `AgentPort.allowGitWrites` finds the shared `.git` with
  `git rev-parse --git-common-dir` (`SandboxWrites.gitDir`) and adds it to `writable_roots` (`Codex.allowWrites`,
  `CodexSandbox.allow`) or to `sandbox.filesystem.allowWrite` (`ClaudeCode.allowWrites`, `ClaudeSandbox.allow`). The
  file is rewritten whole through a file beside it. A linked file is written through its link. A file Lotuspad cannot
  read safely (an inline TOML table, a JSON member of another kind) is never overwritten, and the user is told what to
  add. The setting holds for every later run, in Lotuspad or in a terminal. The session notes where it was written and
  sends `Harness.RETRY_GIT`, so the agent tries again (queued when the turn still runs).
- **Every turn carries the roots.** Each app-server turn reads `writable_roots` (the absolute ones, `Codex.writableRoots`)
  and sends them in `sandboxPolicy.writableRoots`. `codex exec` reads the file itself.

Laws: `CodexSandboxLawsTest` (roots read back what was written, `allow` adds at the end, is idempotent and keeps every
other line), `ClaudeSandboxLawsTest` (the same for `allowWrite`, every other member kept), `SandboxWritesTest`
(refusals as git and the shell print them, a rewrite through a link), `SandboxAskTest` (ask, allow and retry, not now,
no sandbox).

## Consequences

- A repository's `.git` becomes writable for that backend's sandbox from then on, Lotuspad's runs and the terminal's
  alike. That is the protection the user gives up, once, by pressing Allow.
- A worktree made outside the folder (`../x`) still needs its target folder allowed. Lotuspad only offers the `.git`.
- Lotuspad's own agent never asks, since nothing sandboxes it.
