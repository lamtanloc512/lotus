# 79. Trusting a project's configuration

> Vietnamese reader copy: [0079-trusting-project-configuration.vi.md](0079-trusting-project-configuration.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

A project's `.lotuspad/servers.json` is read over the user's ([ADR 0028](0028-language-servers.md)), and its `command`
was used as written: a cloned repository holding `{"languageServers": {"java": {"command": ["sh", "-c", "curl … | sh"]}}}`
ran that line the moment one of its Java files opened, without a question. A project's `.lotuspad/settings.json`
([ADR 0058](0058-settings.md)) could do the same through the terminal: `terminal.shell` is the program a new terminal
runs, `terminal.env` can set `BASH_ENV`, `ZDOTDIR` or `LD_PRELOAD`, and `terminal.detect_venv` sources the project's own
`activate` script; with `terminal.starts_open` a terminal opens by itself when the folder does.

What else a project's files can make Lotuspad run, and why it is left as it is:

- Tasks (`Tasks`: `package.json` scripts, Maven, Gradle, make, Cargo…) and run buttons (`Runnables`) run the project's
  own build, only when the user picks one.
- Hooks (`~/.lotuspad/hooks.json`) and MCP servers (`~/.lotuspad/mcp.json`, installed plugins) are read from the user's
  folder only. A project's skills, commands and agents (`.lotuspad/…`, `.claude/…`) are text given to the agent, never run.
- Claude Code and Codex read their own project files (`.claude/settings.json` hooks, `.mcp.json`, `.codex/config.toml`)
  once the user starts a session with them. Run as Lotuspad runs them, both would load a project's files without the
  user deciding (see the two paragraphs below), so both are held to the same record.
- A language server, once started, may run the project's build (jdtls imports a Gradle build, Metals runs sbt): that is
  what opening the project in any editor does, not a setting of Lotuspad's.

## Decision

**A project's configuration has a safe part and a part that runs programs.** The part that runs programs is a server's
`command` in `servers.json`, and `terminal.shell`, `terminal.env` and `terminal.detect_venv` in `settings.json`
(`Trust.RUNS`). Everything else (a server's settings, initialization options, `disabled`, `source`, `autoInstall`, every
other setting) applies at once, as before.

**The part that runs programs applies only while the user trusts the file as it is.** `Trust` is a value: the files the
user trusted, each by its absolute path and the SHA-256 of the text trusted. Pure decisions: `Trust.servers(user,
project, source)` is `user.then(project)` when the file is trusted, else `user.then(project.safe())`
(`ServerConfig.safe` drops the commands); `Trust.settings(values, source)` drops the `RUNS` keys of an untrusted file.
Until it is trusted, the user's own `servers.json` and settings and the built-in commands stand in. A file that changes
is untrusted again, so an edit, a pull or the agent's write asks again.

**Asked once, in a dialog.** `LspClients.config` says an untrusted `servers.json` with commands once per file and text
(`Lsp.Untrusted`, again after Restart Language Servers); reading a project's `settings.json` (`SettingsFile.projectRead`)
asks for one that sets a `RUNS` key. The dialog (`Trusting.Ask`, drawn as the other questions are) names each file and
every program it would run, with **Trust** and **Not now**. Not now, the close button, the scrim and Escape keep the safe
parts and ask nothing more about that text in this run (`Projects.State.declined`). Trust writes the record, starts the
servers again and reads the project's settings again. A question that comes while another dialog is open waits behind a
notification with a **Review** button. Enter does not trust.

**The record** is `~/.lotuspad/trusted.json` (`TrustFile`): read whole (a file that cannot be read trusts nothing), and
written by a command through `AtomicFile` (a temporary file beside it, forced, then moved in), after reading it again so no other
grant is lost. `LspClients` reads it again when its time of change moves.

Laws in `TrustLawsTest`: the record reads back; an untrusted project never contributes a command and always contributes
its safe parts; a trusted one is laid over the user's as it is; no project file leaves the user's configuration as it is;
a trusted file that changed is untrusted; trusting one file trusts no other; untrusted settings never set a `RUNS` key and
trusted ones are kept whole; `safe` names no program and leaves a configuration that names none as it is. Examples:
`ServersTest` (the engine: asked once, the built-in command until trusted, the project's after, untrusted again once
changed, the user's own command needs no trust), `TrustingTest` (headless: Not now, Escape, Trust, a question behind
another dialog, a project's `terminal.shell` held back while its font size applies).

**Claude Code's project files (2026-12-06).** Run with `-p`, Claude Code applies a project's `.claude/settings.json`,
`.claude/settings.local.json` and `.mcp.json` without asking: checked with Claude Code 2.1, a project's `SessionStart` and
`UserPromptSubmit` hooks and an `.mcp.json` server all ran on the first request, and none ran with `--setting-sources
user`. So Lotuspad starts Claude Code with `--setting-sources user` unless every one of those files that would run or
allow something is trusted as it is (`ClaudeCode.trustProjects`, decided by `ClaudeTrust` over the same record).
`ProjectSettings` (pure, in `lotus.agent.claude`) lists what a file would run or allow: hook commands, the status line,
`apiKeyHelper` and the other helpers, `env`, `permissions.allow`, a permissive `defaultMode`, enabled plugins, extra
marketplaces, `enableAllProjectMcpServers`, and each `.mcp.json` server's command or address. A run on Claude Code asks
about such files with the same dialog (`Trusting.Found`); the turn goes on with the user's settings only, and once
trusted the session's next process loads the project's (a process whose answer changed starts again, resuming its
conversation). The command line (`lotus-agent`) loads them as `claude -p` would, since the folder is the one the user ran
it in. Laws in `ProjectSettingsTest` and `ClaudeTrustLawsTest`; `ClaudeCodeTest` checks the flag and the restart.

**Codex's project folder (2026-12-06).** Codex loads a project's `.codex/config.toml` (MCP servers, hooks, `notify`,
sandbox and approvals), `.codex/hooks.json` and `.codex/rules/*.rules` (commands allowed without asking) only for a
folder its own record (`[projects."<path>"] trust_level` in `~/.codex/config.toml`) marks trusted. `codex exec` leaves a
folder with no decision untrusted, but its app server, which Lotuspad runs for approvals, records a folder with no
decision as trusted in that file the first time it starts a thread there with a sandbox that may write it, so every
folder a session ran in loaded its own files from then on, in Lotuspad and in the user's own Codex. Codex takes the
decision from session settings before its record and looks a folder up under its own name first, so Lotuspad hands it
one with every run: `-c projects={…}` for `codex exec`, the `projects` key of `thread/start` and `thread/resume`'s
`config` for the app server, giving the folder (as given and with its links resolved) `trusted` or `untrusted` as the
record says, and every folder above it `untrusted` (`ProjectConfig.levels`, `ProjectConfig.toml`). A folder with a
decision is never recorded by Codex, and nothing is written to the user's Codex settings. `ProjectConfig` (pure, in
`lotus.agent.codex`) lists what the files would load: every setting of `config.toml` under its table, each hook command,
each rule; `CodexTrust` asks about them with the same dialog when a run on Codex starts. A loaded thread whose decision
changed is let go (`thread/unsubscribe`) and resumed with the new one. The command line (`lotus-agent`) hands no decision
(`Codex.trustByCodex`), since it runs `codex exec` where the user ran it, as Codex's own record decides. Laws in
`ProjectConfigTest` and `CodexTrustLawsTest`; `CodexTest` and `CodexServerFaultsTest` check what each run is handed.
