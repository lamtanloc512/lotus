# Security

## Reporting a vulnerability

Please report a vulnerability privately, not in a public issue: open
[lamtanloc512/lotus-ui](https://github.com/lamtanloc512/lotus-ui), then **Security › Report a vulnerability**
(GitHub's private vulnerability reporting). Say what you found, the version, and how to reproduce it. A report is
read by the maintainer, who answers when there is a fix or a question; this is a beta project run by one person, so
there is no response time promised.

## Supported versions

Only the newest beta release gets fixes (see the [releases](https://github.com/lamtanloc512/lotus-ui/releases)).
Update before reporting something that an older build shows.

## What to expect from Lotuspad: the safety model

Lotuspad is a code editor with a coding agent that can read files, edit them and run commands on your computer. What
it asks before doing so depends on the session's mode and on the backend that runs the agent.

| Mode | The own agent (AgentScope) | Claude Code backend | Codex backend |
|---|---|---|---|
| Plan | read only; changes nothing | Claude Code's `plan` mode | `read-only` sandbox |
| Ask | reads freely; asks before every edit and command; commands run in its sandbox | `default`: asks before edits, commands and fetches | `read-only` sandbox |
| Edits | edits in the folder run unasked; commands ask and run in its sandbox | `acceptEdits`: edits in the folder run unasked, the rest asks | `workspace-write` sandbox |
| Auto | runs everything without asking; commands run **in its sandbox** | `auto`: Claude Code's classifier lets safe actions run and asks about the rest | `workspace-write` sandbox, with network access |

- The own agent's commands run through `/bin/bash` as your user, inside an OS sandbox (ADR 0103): Seatbelt
  (`sandbox-exec`) on macOS, bubblewrap (`bwrap`) on Linux. A command may read your files except your secrets
  (`~/.ssh`, `~/.aws`, `~/.gnupg`, the keychains and keyrings, `~/.netrc`, `~/.git-credentials`, and Lotuspad's
  `agent.properties` and `secrets.json`), may write only in the project folder, its repository's `.git`, the
  temporary folders and the build and package caches (`~/.m2`, `~/.gradle`, `~/.npm`, `~/.pnpm-store`,
  `~/.yarn`, `~/.cargo/registry` and `~/.cargo/git`, `~/go/pkg`, `~/.cache`, and `~/Library/Caches` on macOS), and may
  use the network unless you turn that off. A malicious command can therefore change what those caches hold (a
  downloaded package) for later builds outside the sandbox. You may add folders under Settings › Agent › Safety ›
  Writable folders; one that is, lies inside or holds a secret (`~`, `~/.ssh`) is left out, so no setting opens your
  keys. A cache or folder that is a link is left out, and the writable folders themselves cannot be removed or renamed,
  so a command cannot swap one for a link to your files. Inside the project a command cannot write what Lotuspad or git
  would run outside the sandbox: `.lotuspad/`, `.claude/settings*.json`, `.mcp.json`, the repository's `config` and
  `hooks` (and the folder `core.hooksPath` names). Lotuspad's own git commands run no `core.fsmonitor` program. The
  sandbox is on in every mode, Auto included; turn it off in Settings › Agent › Safety.
- A command the sandbox stops may be run outside it only through `execute_outside_sandbox`, which always asks you
  first, in Auto too; a hook's allow does not answer for it. Pressing Allow runs that one command with your full rights.
- Where there is no sandbox (Windows, or Linux without a working `bwrap`), the session says so once and commands run
  with your full rights, as before. In Auto mode nothing then stands between a model's mistake, or a prompt injected
  through a file or a web page it reads, and your computer. Even inside the sandbox an Auto run can change anything in
  the project. Use Ask or Edits for projects you do not trust, and keep Auto for folders you can lose.
- Lifecycle hooks (ADR 0102: yours in `~/.lotuspad/hooks.json`, imported from `~/.claude/settings.json`, and a trusted
  project's `.claude` settings and `.lotuspad/hooks.json`) run with your rights, outside the sandbox, as Claude Code
  runs them. A project's hooks and MCP servers (`.lotuspad/hooks.json`, `.lotuspad/mcp.json`, `.claude/settings*.json`,
  `.mcp.json`) run only once you trust the file as it is; a cloned project asks first, and a changed file asks again.
- Rules you allow in the settings (`Permissions`) run matching commands without asking in every mode except Plan.
- The Claude Code and Codex backends run as those programs do: their own sandbox, permission settings and hooks
  apply (`~/.claude`, `.claude`, `~/.codex`), and Lotuspad does not widen them except when you press Allow on a card
  (for example, letting a sandbox write `.git`).
- Plugins, MCP servers and skills you add are code and instructions you choose to trust; an MCP server or a plugin
  hook runs with your rights.

## Where secrets are kept

API keys you enter in Settings are stored in plain text in `~/.lotuspad` (`agent.properties`), a file readable only
by you (permissions 600 where the system supports them). They are not encrypted. A key can also come from the
`ANTHROPIC_API_KEY` or `OPENAI_API_KEY` environment variable. Codex and Claude Code keep their own sign-ins; Lotuspad
never holds those accounts' credentials. Conversations are kept on disk in `~/.lotuspad` too and can contain what the
agent read, including secrets in your files.

## Releases

The macOS and Windows builds are not signed yet (see the README inside each download). Check the `SHA256SUMS` file
of the release against what you downloaded.
