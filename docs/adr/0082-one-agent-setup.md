# 82. One agent setup for every provider

> Vietnamese reader copy: [0082-one-agent-setup.vi.md](0082-one-agent-setup.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted
- **Context:** Lotuspad keeps the user's MCP servers, skills, commands, subagents and plugins in `~/.lotuspad` ([ADR 0067](0067-agent-plugins.md)), but only its own harness used them. Claude Code and Codex read their own folders (`~/.claude`, `~/.claude.json`, `~/.codex`), so the Customize section showed a note instead of what they load, and the user could not tell or control what went into the agent's context. On this machine Claude Code loads 199 skills, 25 plugins and 57 MCP servers, Codex 1,648 skills and 22 servers.

## Decision

**Lotuspad is the one source.** What the agent may use lives in `~/.lotuspad` (ADR 0067's store) and in each project's `.lotuspad`. Lotuspad never writes into `~/.claude`, `~/.claude.json` or `~/.codex`, with one exception named below (Codex's `auth.json`).

**Import, once per item.** At launch a command off the UI thread (`Importer`) copies into Lotuspad what Claude Code and Codex have that it has not imported yet:

- Claude Code: the user's MCP servers (`~/.claude.json` `mcpServers`), skills (`~/.claude/skills/<name>`), commands (`~/.claude/commands`), subagents (`~/.claude/agents`), and installed plugins (`~/.claude/plugins/installed_plugins.json`, on or off as `~/.claude/settings.json` `enabledPlugins` says).
- Codex: MCP servers (`[mcp_servers.<name>]` of `~/.codex/config.toml`, off when `enabled = false`), skills (`~/.codex/skills/<name>`, hidden folders left out), subagents (`~/.codex/agents/*.toml`, written as Markdown), and plugins (`[plugins."name@market"]`, from `~/.codex/plugins/cache/<market>/<name>/<version>`, newest version).
- A ledger, `~/.lotuspad/imported.json` (`Ledger`), keeps every source key (`claude:skill:review`, `codex:mcp:context7`) with the item it became. `Import.plan` copies only what the ledger lacks, so an item the user deletes in Lotuspad never comes back, and a name Lotuspad already has wins: the source is recorded and nothing is copied. Claude Code's comes before Codex's of the same name.
- **Each agent keeps what it had.** An imported item is on only for the agents that had it: Claude Code's for Claude Code, Codex's for Codex, an item both had (the same name in both) for both. Lotuspad's own harness gets nothing imported. Using an item across agents is a switch the user turns on. These defaults are a switch layer computed from the ledger (`Ledger.defaults`), not stored, so the items imported before this rule follow it without a new import. A plugin is an id (`name@market`), so the same plugin from two marketplaces is two items, one per agent.
- Not imported: a project's local-scope servers in `~/.claude.json` (`projects[dir].mcpServers`), marketplaces (the plugins themselves are), Codex custom prompts. claude.ai account connectors (Gmail, Drive…) live in the account and cannot be copied; under `--strict-mcp-config` Claude Code does not load them, and the page says so.

**Items and switches.** An item is a kind and a name (`Item`: MCP, PLUGIN, SKILL, COMMAND, AGENT). A switch layer (`Switches`) maps an item to on or off per target (`Target`: LOTUS, the own harness for the Anthropic and OpenAI providers; CLAUDE_CODE; CODEX). An item no layer names is on.

- Layers: a plugin's own on/off in `plugins.json`, then the import's defaults (`Ledger.defaults`, which only turn targets off), then `~/.lotuspad/setup.json`, then the project's `.lotuspad/setup.json`. They combine as a monoid: the empty layer is the identity, and a later layer wins per item and target.
- A project adds items of its own: `.lotuspad/mcp.json`, `.lotuspad/{skills,commands,agents}`, and `.claude/{skills,commands,agents}`. Its `.mcp.json` and `.lotuspad/mcp.json` servers count only while the project is trusted ([ADR 0079](0079-trusting-project-configuration.md)).
- A plugin's parts follow the plugin: a part is on when its plugin is on and no layer turns the part off.
- `Effective.of(inventory, layers, target)` is what a target gets.

**Each run projects the effective set, purely.** `Projection` turns the set into files and flags; `RunFolder` writes them under `~/.lotuspad/run/<target>/<key>` (the key is a hash of the files, so equal sets share a folder, and a folder is rewritten only when its set changed). Files are links to Lotuspad's own folders, so nothing large is copied.

- **Claude Code** runs with `--strict-mcp-config --mcp-config <run>/mcp.json` (the servers, the plugins' included: Claude Code loads no plugin's `.mcp.json` under the strict flag), `--plugin-dir <run>/plugins` (a link per plugin that is on, one per plugin name: Claude Code names a plugin's servers by its name alone), `--settings <run>/settings.json` (the user's `~/.claude/settings.json` without `enabledPlugins` and `extraKnownMarketplaces`, so hooks, permissions and env stay), and `--append-system-prompt-file <run>/memory.md` (the user's `~/.claude/CLAUDE.md` with its `@` imports, and `~/.claude/rules/*.md`: these load only with the user source, which is left out).
  - A trusted project: `--setting-sources project,local` and `--add-dir <run>/home`, whose `.claude/{skills,commands,agents}` link Lotuspad's own items, so their names stay bare. The project's own `.claude` files are loaded by Claude Code itself, whatever their switch for Claude Code says.
  - Any other project: `--setting-sources ""`, which loads no setting source and no added directory's `.claude`; Lotuspad's items go in a plugin of its own, `lotuspad`, so their names read `lotuspad:<name>`.
  - Never `--bare`: it turns off the subscription sign-in.
  - Kept: Claude Code's built-in skills and plugins.
- **Codex** runs with `CODEX_HOME=<run>`: a `config.toml` that is the user's own with every `mcp_servers` and `plugins` table taken out (`CodexToml.base`: the model, features and project trust stay) and the effective servers written in (`CodexToml.render`); `skills/<name>` links for skills, a plugin's included; `agents/<name>.toml` from Markdown subagents; and links to `~/.codex`'s `auth.json`, `sessions`, `archived_sessions`, `AGENTS.md`, `rules` and `hooks.json`, so the sign-in and the threads carry on. Codex has no custom commands; they are not projected. Its bundled plugins and system skills stay.
  - Codex may write `auth.json` anew instead of through the link when it refreshes a token. Before and after each run, `RunFolder.heal` copies a newer `auth.json` back to `~/.codex` and links it again, so `codex` in a terminal stays signed in.
  - The app server runs once per run folder, so projects with different sets run on separate servers.
- **Lotuspad's own agent** loads only what `Effective.of` gives LOTUS: `SkillFiles` takes a filter, and the MCP servers are filtered before they connect.

**The page.** Settings has a section **Skills & MCP** (`SetupView`):

- A scope switch, Global or This project; Global writes `~/.lotuspad/setup.json`, This project the project's `.lotuspad/setup.json`.
- Groups for MCP servers, Plugins, Skills, Commands and Subagents. Each row shows where it came from (Lotuspad, imported from Claude Code, imported from Codex, the project, a plugin) and a switch per target. On the project scope a switch that only inherits shows the global value, dimmed.
- Add (the Customize forms) and remove (`Customize.Removing`) as before; Import Again runs the import, which only brings what the ledger lacks.
- The Customize section of the right-hand panel lists what the shown session's provider gets, instead of the old note.

**Laws** (jqwik, `lotus.agent.setup`):

- `SwitchesLawsTest`: combining is associative with the empty layer as identity; the right layer wins per item and target; `parse(render(s))` is `s`.
- `ImportLawsTest`: importing twice equals importing once; a source in the ledger is never copied; a name Lotuspad has is never copied; at most one source becomes an item; the ledger reads back as written; the import's defaults only turn targets off, name only items copied in, and leave each such item on for exactly the agents that had it.
- `EffectiveLawsTest`: an item switched off for a target is in no projection for it; an empty project layer gives the global set; a part of a plugin that is off is never there.
- `ProjectionLawsTest`: Claude Code's `mcp.json` and Codex's servers read back as the set; the folder key is the same for the same set.
- `CodexTomlLawsTest`: `read(render(servers))` is the servers; `base` keeps every other table and drops every `mcp_servers` and `plugins` one; a Codex subagent reads back as written.
- `ClaudeFilesTest` and `SetupStoreTest` check the readers and the shell on a disk laid out as Claude Code and Codex lay theirs: import once, a deletion that stays, a project's switch, the run folders, the sign-in linked again.

## Consequences

- What the user sees on the page is what each agent gets, and a project can differ from the rest.
- An agent does not get another's plugins by default: a Codex plugin loaded into Claude Code, or the same plugin from two marketplaces loaded twice, failed or clashed on names.
- Lotuspad's own harness starts with only what was made in Lotuspad; the user turns imported items on for it one by one.
- The first launch copies what the other agents have (here about 90 MB of skills); later launches copy only what is new.
- Claude Code loses the user's `~/.claude` skills, plugins and servers unless they were imported, and claude.ai connectors entirely.
- A trusted project's own `.claude` files still load in Claude Code whatever its switch says; Lotuspad can turn off only what it hands over.
- Slash commands (2026-12-07): the composer's `/` offers Lotuspad's own commands, then what the backend runs itself, then the custom commands and the skills. For Claude Code, that is the `slash_commands` its last start in the folder listed (skills, plugins' commands, MCP prompts as `mcp__server__prompt`; `AgentPort.commands`), sent as typed so Claude Code runs them; a skill not listed there is sent as a request to use it (`Skills.withNative`, `Skills.invocable`; laws in `SkillsLawsTest`). Typing a plugin's command by its own name finds it (`HarnessView.matching`, `MentionPopupTest`). Lotuspad's own agent does not offer MCP prompts yet: AgentScope's MCP client does not expose them.
