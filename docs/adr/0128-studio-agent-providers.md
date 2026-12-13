# 128. Lotus Studio's agent providers, keys and the Agent settings

> Vietnamese reader copy: [0128-studio-agent-providers.vi.md](0128-studio-agent-providers.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Proposed (step 17 of ADR 0110's roadmap)
- **Context:** Lotus Studio's AI section offered five providers, but only Anthropic and
  OpenAI-compatible services ran: Claude Code, Codex and OpenCode were listed and did nothing. A key
  could only be given by editing `agent.properties` by hand or through the environment, the page
  never said whether a provider could run, and the Agent section was empty, so the engine always
  ran with its built-in options. Lotuspad does all of this inside one class (`ScopeAgents`); Studio
  needs the same in its layers (ADR 0110).

## Decision

**One port routes every provider.** `infrastructure.agent.Backends` is the `AgentPort` the
container makes. At each run it reads the provider off the settings: Anthropic and OpenAI go to
AgentScope (`SettingsAgent`, one `Agents` per folder, model, key and options); Claude Code, Codex
(its app server first, so it stops to ask, and `codex exec` when that cannot start) and OpenCode go
to `lotus-agent`'s runners, each found on the search path when first used and looked for again
while it is missing, so a program installed while the window is open is found. A session's later
calls (answers, steers, stops) go to the provider its turn ran on, whatever the settings say by
then, as an approval must be answered by the agent that asked. A program that does not know the
session is told the conversation so far (`Replay`).

**Keys are kept by the port, never by the state.** `KeyFile` keeps one `<provider>.api_key` line
per service in `~/.lotus-studio/agent.properties`, written whole and readable by the user only; a
key in the environment (`ANTHROPIC_API_KEY`, `OPENAI_API_KEY`) wins over it. The page holds a key
only while it is typed in the key dialog: Continue sends it in `SaveApiKey` and shuts the dialog,
which forgets it, and what comes back is an
`Access`, whose key is masked (its first and last four characters). Every value that carries a key
(`AiMessage.TypeKey`, `SaveApiKey`, `SettingsPage.AiPage`, the engine's cache key) masks it in
`toString`. A key changed while the window is open reaches the next request, because the engine's
cache is keyed by it. An OpenAI-compatible service on this machine (`localhost`, `127.0.0.1`,
`[::1]`) runs with no key.

**The AI section says how the chosen provider stands.** When the section comes into view, or
another provider is chosen while it shows, `AiFollowsPage` sends `AiMessage.Check`; the answer
(`Access`: installed, the account in the provider's words, the masked key) is drawn under the
section's settings. A service shows its masked key
with Forget and Connect (or Change key), which opens a dialog (`AiMessage.Connect`,
`SettingsPage.AiPage.connecting`, `ui.settings.KeyDialog`): the provider's name, where the key is
kept, a field, and Continue; Escape, the close button or a press outside shuts it with nothing
kept; a command line shows whether
it is installed, with Install running its install line in a terminal tab, and its account, with Sign
in running `claude auth login` or `codex login` there. OpenCode signs in as Lotuspad's does: through
its own server, with the OpenCode Console account (`StartOpenCodeSignIn`, `FinishOpenCodeSignIn`,
`AgentPort.openCodeSignIn`); its page opens in the browser, a notification opens it again, the wait
ends within ten minutes, and its end is told even with the page shut; the account's keys stay with
OpenCode. Its Providers row runs `opencode auth login` in a terminal to give it a provider's own key.
Each answer asks readiness again, so the composer follows a key saved or a program installed.

**The Agent section sets how the agent works.** `AgentSectionSettings` lists Lotuspad's agent
settings (the mode a new session starts in, steps, instructions, plan reminders, commands allowed
without asking, when to sum the conversation up, the sandbox, its network and writable folders), and
the pure `Working.of(settings)` reads them into the mode and `AgentOptions`; generative UI stays off,
as the window does not draw it. A new session starts in the chosen mode.

**Each run is handed the setup store.** Claude Code gets the store's flags for its folder
(`SetupStore.claudeSetup`); Codex runs with the `CODEX_HOME` the store writes for the folder, one
runner and one app server per such home, its sign-in linked again after each run; the agent run by
AgentScope connects to the MCP servers the switches leave on for Studio (`Target.LOTUS`). A server
that cannot start (a secret missing, a clashing variable) is said once per folder and provider.

**A project's own agent files run only once trusted.** The files that would make Claude Code or
Codex run something (`.claude/settings.json`, `.claude/settings.local.json`, `.mcp.json`, Lotuspad's
`.lotuspad/hooks.json` and `.lotuspad/mcp.json`, and the `.codex` folder) are asked about through
the record a project's `servers.json` is trusted in (`trusted.json`, the pure `ProjectFiles` over
`domain.lsp.Trust`): each by its text, so a file changed since is asked about again. Until then a
run loads only the user's own settings. A run in such a folder sends `TrustMessage.Ask`, which opens
the question, or waits behind a notification while another dialog is open; trusting only agent files
leaves the language servers running.

**The provider's models are offered.** `Access` carries the models the provider lists (Claude Code's,
Codex's and OpenCode's own lists, a service's through `Catalog` with its key), and the AI section
offers them as a select (the one in use and a chevron; a press opens `ContextMenu.ModelChoice`, a
menu of every model that scrolls when long, the one in use checked) whose pick names it in the Model
setting, a command line also its own default (an empty Model). While a provider lists none (a service before a key is kept, a command
line not yet asked) the section offers `Access.suggested` instead, said to be suggested: the newest
models for Anthropic and OpenAI, Claude Code's aliases, none for Codex and OpenCode, whose names
depend on the account.

**The agent run by AgentScope runs the user's hooks.** Each agent made for a folder is given the
commands after an edit (`afterEdit`) of Studio's `~/.lotus-studio/hooks.json` and the lifecycle
hooks the setup leaves on for Studio (`Effective.Payload.Hook` of `Target.LOTUS`): that file's
`hooks`, what the import brought from Claude Code, and the project's own (`.claude/settings.json`,
`.claude/settings.local.json`, `.lotuspad/hooks.json`) only while its files are trusted. They run
before and after each tool call, on each request, at a session's start and when it would stop, as
ADR 0102 has them, a hook that asks putting the call to the user even in Auto; their
`transcript_path` is the session's file in Studio's store (`SessionStore.transcript`). What could not
be read of them is said once with the folder's other problems.

**The palette reaches the provider too.** Run Command in Background asks `AgentPort.background`
for the session (AgentScope's agents only), Change Effort sets `ai.effort` to the next effort the
provider takes (`Efforts`), and Always Allow answers the calls and adds a rule for each to
`agent.allowed_commands` (`Allowing`, `Permissions.ruleFor`; a rule with a comma or a line break is
left out, as the list could not hold it). An answer and a move to the background go to the agent
the session's turn ran on, so a change of settings meanwhile never answers it from another agent.

**Compact Conversation sums a session up in the background.** The command asks the model, once and
in a session of its own that is forgotten after (`AgentPort.summarize`, which runs on whichever
provider the settings name, its tools refused), to sum up the shown session's conversation up to
where it stands, leaving out the steers the model has not read (`domain.agent.Compaction`, kept per
session in `Waiting`; `SumUp`). The session goes on meanwhile. The summary goes in once the session
is idle, at once or when its turn ends: it is added after the items it sums up, which stay for the
user, the transcript is written, and the engine forgets the conversation (`ForgetMemory`), so the
next request carries the summary and what followed it (`Replay`). Nothing is asked when nothing was
asked since the last summary or while one is being made; a summary whose conversation changed
meanwhile (a rewind) is dropped, and a failure is said.

**Show What a Request Carries asks the backend the session runs on.** The command opens a dialog
over the window and asks, off the UI thread, what that backend loads in front of each request
(`ReadContext`, `AgentPort.context`): Studio's own agent lists its prompt, instruction files,
memory, skills, subagents, tools and MCP servers with how they are cached; Claude Code counts them
in its running process, or else in a short-lived one; Codex reads them from the disk; OpenCode says
nothing. The dialog adds the session's own conversation when the backend counted none, and only
what goes with the next request alone when it did, and settles the whole to the backend's count, or
else to the model's last count of the session (`domain.agent.Carried`, shown in `Inspect`). An
answer that comes back after the dialog shut, or for another session, is left out.

**Inline Assist rewrites lines in place.** ⌃↩, the palette's Inline Assist or the editor toolbar's
sparkles open a bar over the editor on the lines the selection touches (the caret's line when none
is selected; a selection that ends at a line's start leaves that line out). The words typed go to
the model once, with no tools, through the same `AgentPort.summarize` as a summary (`AskRewrite`),
with up to 3000 characters before the lines and 1500 after; the answer, cleaned of a code fence and
blank lines around it and ending as the lines did, is shown as a diff against them, to accept (⌘↩)
or discard (Escape), or to ask again with other words (Enter). Accepting puts it in as one edit,
which Undo takes back, and only while the lines are as they were when the model was asked; a
read-only file or one with no name is refused (`domain.inline.InlineAssist`,
`application.inline.InlineHandler`, `ui.inline.InlineView`).

**What the agent may do is the user's alone.** The AI and Agent settings are not `perProject`: a
project's `.lotuspad/settings.json` cannot name the provider, the service's address, the commands
run without asking or the sandbox, since opening a folder must not send its code or a key elsewhere
or widen what the agent may run.

## Consequences

- Laws: `WorkingLawsTest` (the defaults are the engine's but generative UI; a mode read back; steps
  at least one; a list's entries never blank), `AccessLawsTest` (a masked key never longer than the
  key, never the key once it is longer than eight characters; only command lines sign in and
  install; the models offered are few, listed, and keep the one in use; a service reached by a key
  always has suggestions, none twice), `EffortsLawsTest` (the next effort is one the provider
  takes; a full round comes back), `CompactionLawsTest` (a summary covers the items as they
  stood, is asked only when something was asked since the last, goes in adding one item and moving
  nothing, waits while the session works, and is dropped once its conversation changed),
  `InlineAssistLawsTest` (the lines hold the selection and are whole lines; an answer is cleaned
  and ends as the lines did; the assist fits its text until the lines change; the prompt holds the
  words and the lines), `CarriedLawsTest` (every part the backend gave is kept; the conversation is added once, whole only
  when the backend holds none; the whole is the backend's count when it counted, never below its
  parts),
  `SummarizeTest`, `AllowingLawsTest` (the list keeps its entries and gains each
  rule once; again changes nothing), `KeyFileTest`, `BackendsHooksTest` (the hooks file's commands
  and lifecycle hooks; a project's only once trusted; a file that cannot be read said),
  `AiHandlerTest` (OpenCode signs in through its server, its page opened and waited for with the
  page shut, its end told and OpenCode asked again), `SettingsAgentTest`, `ProjectFilesLawsTest` (a folder whose files run nothing
  asks nothing; trusting what is asked leaves nothing; a file changed since is asked again),
  `ProjectTrustTest`.
