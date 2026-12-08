# 95. Adding an MCP server, with its secrets kept out of files

> Vietnamese reader copy: [0095-mcp-connect.vi.md](0095-mcp-connect.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** The Customize section's + menu added an MCP server from one free-text field (`NewParts.server`) and wrote it, tokens included, as plain text into `~/.lotuspad/mcp.json`, at user scope only, without ever trying it. The owner asked that adding a server be easy (paste anything and it works) and safe (a secret is never written in plain text to a config file). Marketplaces stay out: they are a preview. This builds on one agent setup for every provider ([0082](0082-one-agent-setup.md)) and agent plugins ([0067](0067-agent-plugins.md)).

## Decision

**A secret store port, `lotus.agent.secrets.Secrets`.** It has `put`, `get` and `delete` by `(service, account)`, and `where()`, the words the UI shows. `Secrets.platform(settings)` picks the store at its first call, never before:

- **macOS:** the login keychain, as generic passwords whose service is `lotuspad:<service>` (`Keychain`). It calls Security.framework in process through FFM (`SecKeychainAddGenericPassword`, `…FindGenericPassword`, `…ItemModifyAttributesAndData`, `…ItemDelete`). The legacy calls take C strings with lengths; `SecItem*` would need CFDictionaries for the same effect.
- **Windows:** the Credential Manager (`CredentialManager`) through advapi32 (`CredWriteW`, `CredReadW`, `CredDeleteW`, `CredFree`). Credentials are `CRED_TYPE_GENERIC`, target `lotuspad:<service>/<account>`, persisted for the user on this machine. A value over 2560 bytes is refused, with a message that says so and suggests keeping it in the file.
- **Linux:** the Secret Service, through libsecret in process when `libsecret-1.so.0` loads (`LibSecret`, schema `org.lotuspad.Secret`), else `secret-tool` on `PATH`, with the value on its stdin (`SecretTool`). Both keep an item under the attributes `service = lotuspad:<service>` and `account`, and libsecret finds items by their attributes alone (`SECRET_SCHEMA_DONT_MATCH_NAME`), so either reads what the other kept; an item libsecret kept under the plain `service` before is still read and deleted. `secret-tool`'s output is read on its own threads while the call waits at most 30 s, so a hung `secret-tool` fails the call instead of blocking it. Either is used only if a first lookup answers, so a machine without a session bus falls through to the fallback.
- **Fallback:** `~/.lotuspad/secrets.json` with mode 600 (`FileSecrets`). It is made owner-only again if its mode was widened. It is not encrypted, and it says so: `where()` is "a file only you can read".

A value never goes into a process's arguments, where `ps` would show it. The package is `lotus.agent.secrets`, beside `setup`, because both the run-time resolution (`setup`) and the dialog (`lotus.pad`) use it, and it is an OOP shell around native resources. `setup` stays pure but for `SetupStore`, and `scope` is AgentScope's alone. Tests use `Secrets.memory()`. The system's store is checked only with `-Dlotus.secrets.real=true`, so CI never pops up a keychain prompt.

**References instead of values (`lotus.agent.References`, pure).** An environment or header value may be `${secret:<name>}`, `${env:VAR}`, `${VAR}` or `${VAR:-default}`. An argument or the address may hold `${secret:<name>}`, and only that: other references there stay as written, for the program that reads them. They are resolved only when a run starts, from lookup functions handed in. The result is a ready server, or the names it lacks (`secret:<name>`). Secrets are kept under service `mcp`, each named in its server's namespace (`References.Namespace`): `<namespace>/<server>/<KEY>`, where the namespace is `user` for the user's file, `project@<key>` for a project's `.mcp.json`, `local@<key>` for a local file and `plugin@<id>` for a plugin's servers (the key is `McpScope.key`, below). A server, a key and a server's name are letters, digits, `.`, `_`, `@` and `-`, so the name reads back whole and splits one way.

A server resolves only its own secrets: `References.resolve(server, namespace, lookup)` does not look up a `${secret:…}` outside `<namespace>/<server>/`, and leaves the server out with `secret:<name> (not <server>'s)`. So a trusted project's `.mcp.json` cannot hand a server `evil` the user's `user/github/GITHUB_TOKEN`, nor a project server named `github` another scope's token. `SetupStore.resolved` does this for every run: each entry's origin gives its namespace (`SetupStore.namespace`); the run folders and Codex's environment then hold only servers already checked, so they resolve with the plain lookup. Names from before namespaces, `<server>/<KEY>`, keep resolving for the server of that name in the user's file and a local file, which only the user writes; in a project's file they count as another's (`Namespace.legacy`), and its secret must be added again. They are not renamed in the store, since a local file in another project may share one.

Each target receives the resolved values differently:

- **Lotuspad's own agent** resolves its servers before it connects.
- **Claude Code:** the shared run folder ([0082](0082-one-agent-setup.md)) keeps the references, so its key and its files never hold a value. Each Claude Code process gets its own resolved copy of `mcp.json`, written with mode 600 inside that run folder under a unique name, and deleted when the process ends (`ClaudeCode.Launch`, `SetupStore.claudeLaunch`): at once, after the wait, when Lotuspad stops or replaces the process and in `ClaudeCode.close` (which the shutdown hook calls, so the JVM cannot halt first), else on `Process.onExit`. A copy a crash or `kill -9` left behind is swept at the next launch: `SetupStore.sweep` deletes the `run/claude/*/mcp-*.json` older than a minute, so a copy a process of another Lotuspad is starting with stays. The copy is not deleted as soon as Claude Code has read it: nothing it says marks that moment, and it may read the file again to reconnect a server. The flags compared to decide a restart are the shared ones, so a new secret value does not restart a session.
- **Codex** is handed names, never values. In its `config.toml` a referring stdio variable becomes `env_vars = ["KEY"]` and a referring header becomes `env_http_headers = {H = "LOTUS_MCP_<SERVER>_HEADER_<H>"}`. The values go into the Codex process's environment as it starts (`Projection.forwarded`, `Projection.forwarding`, `Codex.at(home, env)`), before Codex's own `PATH` and `CODEX_HOME`, which they never replace. `env_vars` forwards a variable under its own name, so two servers cannot each have their own `GITHUB_TOKEN`: the later server whose variable another already forwards with a different value is left out with a note (`b: Codex gives one value of GITHUB_TOKEN to every server, and a has it`), as is a server whose variable is one Codex or the system reads (`PATH`, `HOME`, `OPENAI_*`, `CODEX_*`, `LD_*`, `DYLD_*` and the like, `Projection.codexOwn`), one whose environment variable's name cannot be a variable, and one with two headers that would go by one variable. The other targets still get such a server.
- A server with a secret in its arguments or address is resolved for Lotuspad's agent and Claude Code like the rest; Codex reads arguments and addresses as written, so it is left out of Codex's file with a note.
- **OpenCode** reads its own MCP servers and gets none from Lotuspad, as before.

A server whose reference does not resolve is not started. The run is told once, with its name and what it lacks (`SetupStore.missing`, `AgentEvent.Note`), and Lotuspad's own agent shows it as failed with that reason. A secret the store could not read (a locked keychain, access denied) says so with the store's words, `secret:<name> (unreadable: …)` (`References.Lookup.unreadable`), rather than asking for a secret that is there.

**Scopes (`lotus.agent.setup.McpScope`).**

- **User:** `~/.lotuspad/mcp.json`, for every project.
- **Project:** `<root>/.mcp.json`, shared through git. It refuses a secret's value and writes only references.
- **Local:** this project for this user only, in `~/.lotuspad/projects/<key>/mcp.json`. The key (`McpScope.key`) is the first 12 bytes of the SHA-256 of the project's canonical path (`McpScope.canonical`): its real path with links followed, and for a linked git worktree the main worktree's, so a session in a worktree or through a link finds the same local servers and secrets. A folder made under the old key, the hash of the path as given, is read while the new one does not exist. It sits in the settings folder rather than the project's `.lotuspad`, which a team may commit; git never sees it.

Local servers count whether or not the project is trusted, since they are the user's own. They take precedence over project and user servers of the same name (`Origin.LOCAL`, `AgentSetup.Whose.LOCAL`).

**The dialog (`McpDraft`, pure; `McpForm`, the view and the machine).**

- **Paste** reads a command line (leading `NAME=value` words, or `claude mcp add` and `codex mcp add` with `-e`, `-H`, `-s`, `--transport`), an `http(s)` address, or JSON as READMEs show it: `{"mcpServers": …}`, `{"name": {…}}`, or one server. It splits what it reads into editable fields and guesses a name from the package or the host. A paste that holds a secret, in a variable, the arguments or the address, empties the Paste field, so the secret shows only masked. A change is a paste unless it adds or deletes one character (`McpForm.keystroke`), so a selection replaced by text of any length counts.
- **Runs as:** a local command (Command and Arguments) or a remote address (Address; SSE when its path ends in `/sse`).
- **Variables:** an environment table, or headers for an address. A name matching TOKEN, KEY, SECRET, PASSWORD, AUTH or BEARER, or a value that looks like a token, is masked (an eye shows it) and defaults to the store. A switch per row keeps it in the file instead. A variable's name must be one (`[A-Za-z_][A-Za-z0-9_]*`), and a header's letters, digits, `-`, `_`, `.` and `@`, so `${secret:…}` reads its secret's name back whole; anything else is refused with a message.
- **Arguments and address:** the same test finds secrets there (`McpDraft.inline`): a flag named like one with its value (`--api-key sk-…`, `--token=…`), a word that starts as a token does, and in the address's query a parameter named like one or a value that starts as a token does (`?apiKey=…`). They are masked in the field (an eye shows them) and in Will run, and go to the store under `ARG_<FLAG>`, `ARG_<n>` or `QUERY_<PARAM>`, the file getting `${secret:…}` in their place. One switch keeps them in the file instead, which a project refuses.
- **Will run** shows the exact command with secrets as `••••`. A warning, which does not block, appears for `npx -y`, `uvx`, `bunx`, `pipx run`, `pnpm dlx`, `docker run` and `curl` or `wget` piped to a shell. A README placeholder left in a value (`<your-key>`) is refused.
- **Add** first connects with the agent's client (`McpProbe`: the MCP SDK's stdio transport with its stderr kept, or AgentScope's builder for HTTP and SSE; 20 s; list the tools; close), in a command. It succeeds with "Connected · N tools", the tool names, then saves. It fails with the error and the server's last stderr lines, and offers Save anyway. The SDK stops reading stderr once stdout closes, so a server that exits at once may lose its last lines. Phases are a machine with an attempt token: an edit starts a new attempt, so an older answer changes nothing.
- **Saving** checks that the name is free in the target file, puts the secrets under the scope's namespace for the project (computed in the command, as it reads the disk), then writes the file. If the file cannot be written, each secret put gets back the value it had, or is deleted if it had none. Removing a server, after the existing confirmation, finds it in `.mcp.json` or the project's `.lotuspad/mcp.json` (`Customize.serverFile`), then deletes the secrets that were its own in its namespace and that no server left refers to in the user's file, any project's local file, or this project's two files (`Customize.serverFiles`); another server's secret it referred to is never deleted.

`NewParts.server` is gone; `McpDraft` replaces it.

## Laws

- `SecretsLawsTest` holds for the fake and the file, and with `-Dlotus.secrets.real=true` for the system's store:
  - `get` after `put` gives the value put, and a second `put` replaces the first;
  - `get` after `delete` is empty, and a second `delete` does nothing;
  - one `(service, account)` never reads another's.
- `ReferencesLawsTest`:
  - a namespace owns every name it makes, and no name of another namespace or another server;
  - a name from before namespaces is a server's own only where `legacy` holds;
  - a secret that is not the server's own is never looked up, and leaves it out with a reason;
  - a server without references resolves to itself;
  - resolving is idempotent once nothing is left to resolve;
  - a missing secret names itself, and its server is not ready;
  - only the environment, the headers and the secrets in the arguments and address change.
- `ForwardedSecretsLawsTest`: Codex's file holds names and no value, and the forwarded variables resolve to the values as written; for several servers whose variables collide, each server is kept or left out once, a kept server's variables resolve to its own values, and no variable is one of Codex's own.
- `CodexTest`: a variable handed in never replaces Codex's `PATH` or `CODEX_HOME`.
- `SetupSecretsTest`: Codex leaves out, with a note, a server whose variable another has or that would set its own, and Claude Code still gets it.
- `ProjectionLawsTest`: Codex's `config.toml` reads back as the servers handed in, forwarded.
- `SetupSecretsTest`:
  - a missing secret leaves its server out and names it;
  - Claude Code gets its own mode 600 copy, while the run folder holds only references;
  - Codex gets the value in its environment and a name in its file;
  - a local server is read for its project only;
  - a project's server cannot read the user's secret, by its new name or its old one, and the line says why; a local server's secret resolves in its project and not in another;
  - a link to a project and a worktree of it have the project's key.
- `ClaudeCodeTest`: a process's own copy is gone when `close` returns, even while the pool that runs `onExit` is busy.
- `SetupSecretsTest`: the sweep deletes a copy older than its age, and keeps a fresh copy and the shared file.
- `McpProbeLawsTest`: the stderr tail keeps the last lines in order; a missing command and a dying server fail with a reason. A real server is checked with `-Dlotus.mcp.real=true`.
- `McpDraftLawsTest`:
  - JSON in each shape, and a quoted command line, read back as the server;
  - saving then resolving in the namespace saved under gives the server tested, and every secret saved is the server's own;
  - the file holds a reference for every value kept in the store;
  - a project refuses exactly when a secret's value would be written;
  - a token's name keeps it in the store until the user says otherwise;
  - a variable is accepted exactly when its name can name a secret, and then every secret saved is referred to whole;
  - a secret in the arguments or the address reaches neither the file nor Will run, saving then resolving gives the server tested, and kept in the file it is refused by a project.
- `McpFormLawsTest`: an answer for another attempt changes nothing; an edit while testing drops the answer; a pasted secret never stays in the Paste field, also when pasted over a selection as long or longer; one character typed or deleted is a keystroke and nothing else is.
- `ReferencesLawsTest`: a secret in the arguments or address resolves, and other references there stay.
- `SecretToolTest`: a `secret-tool` that hangs is given up on in its time; what it says is read; it finds items by the attributes `LibSecret` keeps them under.
- `SetupSecretsTest`: a secret the store cannot read names the store's reason.
- `ForwardedSecretsLawsTest`, `SetupSecretsTest`: a secret in the arguments or address keeps the server from Codex, and Claude Code's copy has it resolved.
- `CustomizeTest` (headless): try, save, then remove with the secret deleted; a failure, then Save anyway; a project refusing a literal value; a local server named as the user's keeps its own secret; a save whose file cannot be written gives a secret back its value; removing a server keeps a secret another project's local server uses, and never deletes another server's; a project server in `.lotuspad/mcp.json` is removed. The pictures come from `McpFormShots`.
