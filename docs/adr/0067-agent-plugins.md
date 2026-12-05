# 67. Agent plugins, skills and MCP servers

> Vietnamese reader copy: [0067-agent-plugins.vi.md](0067-agent-plugins.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** The agent could already read skills, custom commands, subagents and MCP servers from files, but the user had to know where each file went and write it by hand. Many plugins and marketplaces have been written for other coding agents in one shared shape. Lotuspad needs to install them, show what the agent may use in the shown session's folder, and let the user add a server, a skill, a command, a subagent or a plugin from the panel.

## Decision

**What a plugin is.** `Plugins` reads the shape other agents share, purely. It names every mistake at once and never throws.

- A plugin is a folder with an optional `.claude-plugin/plugin.json` and its parts in their usual folders: `skills/<name>/SKILL.md`, `commands/*.md`, `agents/*.md` and `.mcp.json`.
- A marketplace is a folder, usually a git repository, with `.claude-plugin/marketplace.json`. It lists plugins and where each comes from: a folder in it, or a git repository.
- Every path stays inside its folder.
- Lotuspad uses a plugin's skills, commands, subagents and MCP servers. Its hooks, language servers, output styles and the rest are named as not used.
- A plugin's parts are named after it. For a plugin `acme`, the skill `review` is `acme:review`, the command `fix` is `/acme:fix`, and the MCP server `db` is `plugin:acme:db`.
- `${CLAUDE_PLUGIN_ROOT}` in a part becomes the plugin's folder, and `${CLAUDE_PLUGIN_DATA}` becomes a folder of the plugin's own that outlives updates.

**Where they are kept.** `PluginStore` keeps what the user added in `~/.lotuspad/plugins`:

- `plugins.json` (`PluginIndex`, a value with laws) lists the marketplaces and the installed plugins, each with whether it is on.
- Marketplaces fetched from git live in `markets/<name>`. A marketplace in a folder on this computer is read where it is.
- Each plugin lives in `installed/<marketplace>/<name>`. What it keeps goes in `data/<marketplace>/<name>`.
- An install copies into a staging folder, within 64 MB and 10,000 files, and reads and checks the plugin there. Only then does it move the plugin into place and write the index. A failed install leaves what was there.
- `PluginStore.add(text)` takes what the user typed:
  - `owner/repo` or a git address is added as a marketplace;
  - a folder with a `marketplace.json` is added as a marketplace;
  - any other folder is installed as a plugin;
  - anything else is refused with a reason.
- The parts of the plugins that are on join the user's and the project's. The agent reads them in Lotuspad and on the command line alike.

**The Customize section.** It is a section of the right-hand panel (`Customize`), read off the UI thread for the shown session's folder (`AgentSetup`).

- It lists the plugins, the MCP servers with how each connected, and the skills, commands and subagents, each with whose it is: the user's, the project's or a plugin's.
- A plugin's switch turns it on or off and rebuilds the agent.
- A press on a part opens its file.
- Two labelled buttons lead its body, sharing the width (`Customize.actions`): **Add…**, whose menu (`Menus.AddToAgent`) adds an MCP Server, a Skill, a Command, a Subagent, or Plugins and Marketplaces, each opening a form (`Customize.Form`, a `Harness.Dialog`); and **Reload**, which reads the section again. The section's header holds no buttons.
- A Marketplaces group lists each marketplace with how many plugins it lists and how many are installed. A press lists its plugins to install.

**Removing and updating.** Every row has a menu (`Menus.AgentRow` of a `Customize.Row`), on a right click and, for plugins and marketplaces, behind a ⋯ button.

- A plugin turns on or off, or is uninstalled: its folder and what it kept are removed.
- A marketplace lists its plugins (Browse Plugins…), is fetched again (Update), or is removed. The plugins installed from it stay.
- A server of the user's is taken out of `~/.lotuspad/mcp.json` with `McpServers.remove`, which keeps the file's other members.
- A skill, command or subagent of the user's or the project's opens, is revealed in the file manager, or moves to the Trash, where it can be restored. A skill goes with its folder when its file is the `SKILL.md` of a folder under `skills` (`Customize.trashed`); anything else goes alone.
- What comes with a plugin is never removed on its own (`Customize.removable`). Its menu item stays disabled and says so.
- Every removal asks first (`Customize.Removing`, a `Harness.Dialog`). The dialog says what goes, what stays, and whether it can come back. A failure is shown in the dialog.

**Adding.**

- **An MCP server.** It is a name and one line: a command (words split at blanks, quotes keep a word whole, leading `NAME=value` words go to its environment) or an `http(s)` address. An address whose path ends in `/sse` is SSE, any other is HTTP (`NewParts.server`).
  - The server is written into `~/.lotuspad/mcp.json` with `McpServers.put`, which keeps the file's other members.
  - A name already there is refused.
  - A file that cannot be read is never overwritten.
  - The file is written beside itself and then moved into place.
  - `Json.render` writes the file. Law: reading what it wrote gives the value back.
- **A skill, command or subagent.** It is a name, a one-line description, and whose it is: You (`~/.lotuspad`) or This project (`.claude` in the folder).
  - `NewParts.file` places it, and `NewParts.text` writes its first text with the front matter the agent reads.
  - An existing file is never replaced.
  - The new file opens in the editor.
- **Plugins.** The form takes `owner/repo`, a git address or a folder.
  - A marketplace stays open in the form with its plugins listed. Each plugin says Installed, Not supported, or offers Install.
- **After any change,** the agent reloads what it uses and the section is read again.

**Laws.**

- `NewPartsLawsTest`:
  - a command line with its words quoted reads back as its program, arguments and variables;
  - an address reads as HTTP or SSE;
  - a new part reads back through the agent's own reader with its name and description;
  - a part's file stays in its folder.
- `McpServersLawsTest`: a server put into a file reads back and the rest stays; a file that cannot be read is never overwritten.
- `JsonLawsTest`: rendered values and objects read back.
- `PluginsLawsTest` and `PluginIndexLawsTest` cover the manifests and the index.

## Consequences

- Plugins written for other agents install here unchanged, as far as Lotuspad uses their parts. Hooks and language servers in a plugin are listed as not used, never run.
- The user's own MCP servers stay in one file that other tools can edit. Lotuspad changes only the member it adds.
- A plugin's own servers and parts are removed only with the plugin.
