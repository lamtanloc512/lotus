# 113. Lotus Studio's Skills &amp; MCP: the store as a value, one performer, the dialog in the page

> Vietnamese reader copy: [0113-studio-skills-and-mcp.vi.md](0113-studio-skills-and-mcp.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-10
- **Status:** Proposed (step 17 of ADR 0110's roadmap, the first half)
- **Context:** Lotuspad's Setup › Skills &amp; MCP (ADR [0082](0082-one-agent-setup.md), its dialog
  [0095](0095-mcp-connect.md), the Claude Code sign-in [0104](0104-claude-code-live-switches-and-mcp-sign-in.md))
  shows what every agent may use and switches it per target. Lotus Studio has the layers
  ([0110](0110-lotus-studio-layers.md)) and the agent ([0111](0111-studio-agent-bridge.md)); the
  page is the fourth piece it needs, and Lotuspad's version calls `Pad.update`, writes the disk in
  the middle of an update and keeps the dialog in `Harness`.

## Decision

**The setup model is `lotus.agent.setup`'s, not a copy.** `Snapshot`, `Switches`, `Effective`,
`Item`, `Target`, `Origin`, `McpScope` and `McpDraft`'s counterpart are read as they are; the store,
the switches' file and the MCP servers' files stay where ADR 0082 and ADR 0095 put them. Lotus
Studio keeps its own folder (`lotus.studio.home`, `~/.lotus-studio` by default), so its store is
`~/.lotus-studio`: the two applications do not share a setup while both are installed.

**The open folder's own files are read as the user's.** `SetupStore.read(root, trusted)` is given
`true`, as a project's `.lotuspad/settings.json` already is: the page lists the project's servers,
and who may *start* one is the agent's decision at a run, not the page's. Nothing is imported or
started by opening the page.

**`domain.setup` is the page's state and rules.**

- `Setup` holds the scope (every project or this one), the filter, the snapshot, the dialog, the
  server the page asks about before removing it, whether it is reading, and what the last write
  could not do. `rows()` gives the rows the page draws: each item once, none of the project's in the
  global scope, only names holding the filter — the law a view of thousands of skills needs.
- `McpDraft` is Lotuspad's `McpDraft`, made pure for the layer: the address is read as text
  (`host`, `path`) instead of `java.net.URI`, which `ArchitectureTest` forbids in the domain. Its
  laws are `McpDraftLawsTest`'s: a pasted server reads back as itself, saving a secret leaves no
  value of it in the file, a project's file refuses one that stays, a reference is never a secret.
- `SetupMessage` carries the dialog's messages too: the dialog is this page's state, so a second
  sealed family would only split one machine in two.

**`application.setup` asks one family, `SetupRequest`.** `Read`, `WriteSwitch`, `SaveServer`,
`RemoveServer`, `ProbeServer` and `SecretsPlace`; a handler that asks a family rather than a
feature's six requests keeps `asks()` honest, and the dispatcher still refuses a family with no
performer. One performer, `infrastructure.setup.SetupPerformer`, does them all on a `StudioSetup`,
whose `SetupStore` is made at its first use (picking the system's secret store reads the platform)
and whose files are Lotuspad's (`ServerFiles`: a server's file, its own secrets, and only those).

**A switch is written, then the store is read again.** The snapshot is the one truth the rows are
drawn from; a write answers with the store as it now is (`Written`), read in the same performer so
the page never shows a switch that was not written. The global scope hides the project's rows, and
a project's switch that only inherits is drawn dim.

**The section is read by a message, never by a call.** `SettingsHandler` sends
`SetupMessage.Show()` when the section is picked (ADR 0110: a feature sends a message, it never
calls another's handler), and the page asks `SetupRequest.Read` itself.

**The dialog is a machine.** Editing, Testing, Connected, Failed: an edit starts a new attempt, so
an answer to an older probe changes nothing (`SetupMessage.Probed` carries the attempt). Save checks
the fields, then connects as the agent would (`McpProbe`, up to 20 s, off the UI thread); a server
that answered is written, and one that did not keeps the dialog open with its error and the last
lines it wrote, and Save anyway writes it. Editing a server keeps its file and its name; adding one
refuses a name the target file has. Removing asks first, then takes the server out of its file and
deletes the secrets that were its own and that no server left refers to.

**An import is shown before it is applied.** "Import again" asks
`Importer.preview()` — added to `lotus.agent.setup` so the plan (what would be copied, and the ledger
it would leave) is the importer's own, not a second copy of its rules — and the page shows the items
by kind; Import applies it (`Importer.run`) and reads the store again. A preview writes nothing.
Between the preview and the apply the sources may have changed, so what is copied is what is new at
the moment of applying: the preview never promises less than it lists, and can list one item fewer
than it copies.

**Claude Code's MCP sign-ins stay Claude Code's.** "Check sign-ins" asks a short-lived Claude Code
(`ClaudeCode.checkMcp`) how its servers stand in the open folder; a server it says waits for a
sign-in gets a button, which runs `ClaudeCode.signIn` (the `mcp_authenticate` page opened in the
browser, the tokens kept by Claude Code, up to five minutes) with the reach its origin gives it: the
project's own server its folder alone, any other every folder. Cancel stops the helper. This is
ADR 0104's behaviour reached without Lotuspad's sessions: Studio's agent is AgentScope, so there is
nothing of Studio's to reconnect — the sign-in is Claude Code's, and its next run in a terminal has
it. A sign-in that fails, or ends with the server still waiting, says so with a Sign in in a terminal
button: it runs Claude Code's own `claude mcp login <server>` in a terminal tab in the folder, Settings
closed so the tab shows. That command reads only Claude Code's own settings, so the line is made
(`TerminalLogin.line`) only for a server they name — `~/.claude.json`, the project's `.mcp.json`, or a
plugin Claude Code turns on (`ClaudeFiles.lists`) — and only for a name no shell acts on once quoted;
otherwise the notification says why. Each word is quoted by the platform's rules, and on Windows the
line is quoted once more for `cmd /c`.

**The words are Studio's.** The target `LOTUS` reads "Studio" (it is this application's own agent),
an item made here reads "Studio" rather than Lotuspad, and a scope's line names Studio's own file
rather than `~/.lotuspad/mcp.json`.

## Consequences

- Laws in `SetupLawsTest`, `McpDraftLawsTest`, `TerminalLoginLawsTest` (a line exactly for a plain,
  listed name; its words read back are the command) and `SetupHandlerTest`; the store and the files end to
  end in `StudioSetupTest`; shots `studio-setup`, `studio-setup-project`, `studio-setup-add`,
  `studio-setup-remote`, `studio-setup-remove`, `studio-setup-import` and `studio-setup-signin` in
  `StudioShotsTest`, looked at.
- The page is complete but for what it does not do yet: a sign-in is not repeated for the folders a
  user-wide server reaches.
- A server edited to another name replaces the named one in its file: the name is fixed while
  editing, so `put` never leaves two servers where one was.
- Secrets an edit stops using stay in the store: deleting them safely needs the other servers' files
  read again, which a removal does and an edit does not.
