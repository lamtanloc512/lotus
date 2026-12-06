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
| Ask | reads freely; asks before every edit and command | `default`: asks before edits, commands and fetches | `read-only` sandbox |
| Edits | edits in the folder run unasked; commands ask | `acceptEdits`: edits in the folder run unasked, the rest asks | `workspace-write` sandbox |
| Auto | runs everything **without asking and without a sandbox** | `auto`: Claude Code's classifier lets safe actions run and asks about the rest | `workspace-write` sandbox, with network access |

- The own agent's commands run through `/bin/bash` (`cmd` on Windows) as your user, with your environment and your
  files. In Auto mode nothing stands between a model's mistake, or a prompt injected through a file or a web page it
  reads, and your computer. Use Ask or Edits for projects you do not trust, and keep Auto for folders you can lose.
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
