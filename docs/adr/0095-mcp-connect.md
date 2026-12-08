# 95. Adding an MCP server, with its secrets kept out of files

> Vietnamese reader copy: [0095-mcp-connect.vi.md](0095-mcp-connect.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** The Customize section's + menu added an MCP server from one free-text field (`NewParts.server`) and wrote it, tokens included, as plain text into `~/.lotuspad/mcp.json`, at user scope only, without ever trying it. The owner asked that adding a server be easy (paste anything and it works) and safe (a secret is never written in plain text to a config file). Marketplaces stay out: they are a preview. This builds on one agent setup for every provider ([0082](0082-one-agent-setup.md)) and agent plugins ([0067](0067-agent-plugins.md)).

## Decision

**A secret store port, `lotus.agent.secrets.Secrets`.** It has `put`, `get` and `delete` by `(service, account)`, and `where()`, the words the UI shows. `Secrets.platform(settings)` picks the store at its first call, never before:

- **macOS:** the login keychain, as generic passwords whose service is `lotuspad:<service>` (`Keychain`). It calls Security.framework in process through FFM (`SecKeychainAddGenericPassword`, `…FindGenericPassword`, `…ItemModifyAttributesAndData`, `…ItemDelete`). The legacy calls take C strings with lengths; `SecItem*` would need CFDictionaries for the same effect.
- **Windows:** the Credential Manager (`CredentialManager`) through advapi32 (`CredWriteW`, `CredReadW`, `CredDeleteW`, `CredFree`). Credentials are `CRED_TYPE_GENERIC`, target `lotuspad:<service>/<account>`, persisted for the user on this machine. A value over 2560 bytes is refused, with a message that says so and suggests keeping it in the file.
- **Linux:** the Secret Service, through libsecret in process when `libsecret-1.so.0` loads (`LibSecret`, schema `org.lotuspad.Secret`), else `secret-tool` on `PATH`, with the value on its stdin (`SecretTool`). Either is used only if a first lookup answers, so a machine without a session bus falls through to the fallback.
- **Fallback:** `~/.lotuspad/secrets.json` with mode 600 (`FileSecrets`). It is made owner-only again if its mode was widened. It is not encrypted, and it says so: `where()` is "a file only you can read".

A value never goes into a process's arguments, where `ps` would show it. The package is `lotus.agent.secrets`, beside `setup`, because both the run-time resolution (`setup`) and the dialog (`lotus.pad`) use it, and it is an OOP shell around native resources. `setup` stays pure but for `SetupStore`, and `scope` is AgentScope's alone. Tests use `Secrets.memory()`. The system's store is checked only with `-Dlotus.secrets.real=true`, so CI never pops up a keychain prompt.

**References instead of values (`lotus.agent.References`, pure).** An environment or header value may be `${secret:<name>}`, `${env:VAR}`, `${VAR}` or `${VAR:-default}`. They are resolved only when a run starts, from lookup functions handed in. The result is a ready server, or the names it lacks (`secret:<name>`). A server's secret for `KEY` is named `<server>/KEY`, service `mcp`. Each target receives the resolved values differently:

- **Lotuspad's own agent** resolves its servers before it connects.
- **Claude Code:** the shared run folder ([0082](0082-one-agent-setup.md)) keeps the references, so its key and its files never hold a value. Each Claude Code process gets its own resolved copy of `mcp.json`, written with mode 600 inside that run folder under a unique name, and deleted when the process ends (`ClaudeCode.Launch`, `SetupStore.claudeLaunch`): at once, after the wait, when Lotuspad stops or replaces the process and in `ClaudeCode.close` (which the shutdown hook calls, so the JVM cannot halt first), else on `Process.onExit`. A copy a crash or `kill -9` left behind is swept at the next launch: `SetupStore.sweep` deletes the `run/claude/*/mcp-*.json` older than a minute, so a copy a process of another Lotuspad is starting with stays. The copy is not deleted as soon as Claude Code has read it: nothing it says marks that moment, and it may read the file again to reconnect a server. The flags compared to decide a restart are the shared ones, so a new secret value does not restart a session.
- **Codex** is handed names, never values. In its `config.toml` a referring stdio variable becomes `env_vars = ["KEY"]` and a referring header becomes `env_http_headers = {H = "LOTUS_MCP_<SERVER>_HEADER_<H>"}`. The values go into the Codex process's environment as it starts (`Projection.forwarded`, `Projection.codexEnvironment`, `Codex.at(home, env)`). Two servers that forward the same variable name share it; the second one's value wins.
- **OpenCode** reads its own MCP servers and gets none from Lotuspad, as before.

A server whose reference does not resolve is not started. The run is told once, with its name and what it lacks (`SetupStore.missing`, `AgentEvent.Note`), and Lotuspad's own agent shows it as failed with that reason.

**Scopes (`lotus.agent.setup.McpScope`).**

- **User:** `~/.lotuspad/mcp.json`, for every project.
- **Project:** `<root>/.mcp.json`, shared through git. It refuses a secret's value and writes only references.
- **Local:** this project for this user only, in `~/.lotuspad/projects/<key>/mcp.json`. The key is the first 12 bytes of the SHA-256 of the project's absolute path, as the workspace files are named. It sits in the settings folder rather than the project's `.lotuspad`, which a team may commit; git never sees it.

Local servers count whether or not the project is trusted, since they are the user's own. They take precedence over project and user servers of the same name (`Origin.LOCAL`, `AgentSetup.Whose.LOCAL`).

**The dialog (`McpDraft`, pure; `McpForm`, the view and the machine).**

- **Paste** reads a command line (leading `NAME=value` words, or `claude mcp add` and `codex mcp add` with `-e`, `-H`, `-s`, `--transport`), an `http(s)` address, or JSON as READMEs show it: `{"mcpServers": …}`, `{"name": {…}}`, or one server. It splits what it reads into editable fields and guesses a name from the package or the host. A paste that holds a secret empties the Paste field, so the secret shows only masked.
- **Runs as:** a local command (Command and Arguments) or a remote address (Address; SSE when its path ends in `/sse`).
- **Variables:** an environment table, or headers for an address. A name matching TOKEN, KEY, SECRET, PASSWORD, AUTH or BEARER, or a value that looks like a token, is masked (an eye shows it) and defaults to the store. A switch per row keeps it in the file instead.
- **Will run** shows the exact command with secrets as `••••`. A warning, which does not block, appears for `npx -y`, `uvx`, `bunx`, `pipx run`, `pnpm dlx`, `docker run` and `curl` or `wget` piped to a shell. A README placeholder left in a value (`<your-key>`) is refused.
- **Add** first connects with the agent's client (`McpProbe`: the MCP SDK's stdio transport with its stderr kept, or AgentScope's builder for HTTP and SSE; 20 s; list the tools; close), in a command. It succeeds with "Connected · N tools", the tool names, then saves. It fails with the error and the server's last stderr lines, and offers Save anyway. The SDK stops reading stderr once stdout closes, so a server that exits at once may lose its last lines. Phases are a machine with an attempt token: an edit starts a new attempt, so an older answer changes nothing.
- **Saving** checks that the name is free, puts the secrets, then writes the file, and takes the secrets out again if the file cannot be written. Removing a server, after the existing confirmation, deletes the secrets it referred to that no server left in the three files refers to.

`NewParts.server` is gone; `McpDraft` replaces it.

## Laws

- `SecretsLawsTest` holds for the fake and the file, and with `-Dlotus.secrets.real=true` for the system's store:
  - `get` after `put` gives the value put, and a second `put` replaces the first;
  - `get` after `delete` is empty, and a second `delete` does nothing;
  - one `(service, account)` never reads another's.
- `ReferencesLawsTest`:
  - a server without references resolves to itself;
  - resolving is idempotent once nothing is left to resolve;
  - a missing secret names itself, and its server is not ready;
  - only the environment and the headers change.
- `ForwardedSecretsLawsTest`: Codex's file holds names and no value, and the forwarded variables resolve to the values as written.
- `ProjectionLawsTest`: Codex's `config.toml` reads back as the servers handed in, forwarded.
- `SetupSecretsTest`:
  - a missing secret leaves its server out and names it;
  - Claude Code gets its own mode 600 copy, while the run folder holds only references;
  - Codex gets the value in its environment and a name in its file;
  - a local server is read for its project only.
- `ClaudeCodeTest`: a process's own copy is gone when `close` returns, even while the pool that runs `onExit` is busy.
- `SetupSecretsTest`: the sweep deletes a copy older than its age, and keeps a fresh copy and the shared file.
- `McpProbeLawsTest`: the stderr tail keeps the last lines in order; a missing command and a dying server fail with a reason. A real server is checked with `-Dlotus.mcp.real=true`.
- `McpDraftLawsTest`:
  - JSON in each shape, and a quoted command line, read back as the server;
  - saving then resolving gives the server tested;
  - the file holds a reference for every value kept in the store;
  - a project refuses exactly when a secret's value would be written;
  - a token's name keeps it in the store until the user says otherwise.
- `McpFormLawsTest`: an answer for another attempt changes nothing; an edit while testing drops the answer; a pasted secret never stays in the Paste field.
- `CustomizeTest` (headless): try, save, then remove with the secret deleted; a failure, then Save anyway; a project refusing a literal value. The pictures come from `McpFormShots`.
