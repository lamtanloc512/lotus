# 76. Bots, and sessions an agent starts

> Vietnamese reader copy: [0076-bots-and-spawned-sessions.vi.md](0076-bots-and-spawned-sessions.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

A sub-agent works inside the session that started it: the user sees it in a card and a dialog, cannot talk to it, and
it runs on the session's backend. The user wants the main agent to hand work to whole sessions instead: each in a tab
of its own, which the user can watch, answer and steer, run by a model chosen for the job (a cheap fast model to read
logs, a strong one to review, Codex for one task, Claude Code for another). Which models are offered is the user's
choice, made once, and a session may narrow it or change a model for itself.

Lotuspad runs three backends. Its own agent (AgentScope) takes Java tools directly. Claude Code and Codex run their own
tools and take others only from MCP servers they are told about.

## Decision

- **Bots** (`Bots`, pure, laws in `BotsLawsTest`). A bot is an id, a name, what it is for (one line the agent reads),
  instructions given with each task, a provider with its address and model, an effort, a mode (Ask, Edits, Plan, Auto)
  and whether each session it runs works in a git worktree of its own. The list is global: `~/.lotuspad/bots.txt`
  (`AgentPort.bots`, `keepBots`; written to a new file and moved over), a header then a block of `key value` lines per
  bot, instructions on one line with `\n` and `\\` escaped. Lines a reader does not know are skipped; any text reads as
  bots or an error.
- **The Bots panel** sits under Projects in the Agent view's sidebar (`Crews.panel`): each bot with its model and
  effort; + makes one on the settings in use and opens it in its dialog (`Crews.Editing`): name, what it is for,
  instructions (an editor), and selects for provider, model, effort and mode (`Crews.select`, a field-like button
  that opens a `Menus.Pick`: the providers the model menu lists, the models listed for the bot's provider with its
  default first, the efforts the provider takes, the four modes), and a switch for the worktree. Save keeps the list;
  Delete takes a bot out.
- **Each session's own bots** (`Bots.Override`, `Layout.bots`): the Overview has a Bots section listing every bot
  on a card of its own (its name, its role, then its model and effort) with a switch that turns it off for this session and selects that give it another model or effort for this
  session alone; ↶ puts it back. The workspace keeps them per session tab (`session-bot <place> <bot> <off> <effort|->
  <model|->`). A session a bot runs says which bot and who started it instead.
- **The crew** (`lotus.agent.Crew`): four tools, the same for every backend. `list_bots` (the bots the calling session
  may use, as it has them), `spawn_session(bot, title, prompt)`, `session_status(session)` (one session the caller
  started: working, waiting for the user, or done, with its last reply; all of them when blank) and
  `message_session(session, text)`. Spawning answers at once with the new session's id: the caller goes on.
- **The window answers** (`Crews`). A call becomes a `CrewDesk.Request` with a future; `CrewDesk.serve`, a stream
  started at launch (`Crews.start`), hands each to the update loop as `Crews.Asked`, which answers from the state and
  completes the future in a command (the call waits up to two minutes). A spawn opens a new session tab titled as
  asked, the caller's session staying shown, rooted in the caller's folder, on the bot's settings with the keys in
  use (`Bots.Bot.settings`, `AgentSettings.sendingAs`, the per-session pick of ADR 0029), in the bot's mode, and sends
  it the bot's instructions followed by the task. A worktree bot first makes `../<folder>-<stamp>-<session>` on a new
  branch (`Crews.TreeMade`), and the session works there from then on (`Layout.moved`: it was placed in its
  parent's folder until git made the worktree; before 2026-12-07 it stayed there, so the bot ran in the parent's folder
  and its tab showed that folder; `CrewTest.aSessionInAWorktreeWorksThereAndItsTabShowsThatWorktree`). Showing its tab
  moves the window to its worktree, and showing the parent's moves it back. In the Projects panel the worktree joins its repository's row, which opens so the worktree's row is the current one, even when git listed the repository before the worktree was made (`Projects.joined`, `Projects.Read`; `CrewTest.showingABotsTabOpensItsProjectAtItsWorktree`). A message goes into a working session's turn as a steer, or is sent as its next request
  when it is idle. The window keeps who started each session (`Bots.Spawned`, and `session-by <place> <parent>
  <bot>` in the workspace); only the session that started one reads or messages it, and a session a bot runs starts
  none of its own.
- **An agent proposes bots; the user decides** (`save_bot`, `delete_bot`). Users rarely set bots up by hand, so any
  agent may propose one: its name, what it is for, instructions, provider, model, effort, mode and worktree, or
  changes to an existing one by id (`Crew.saveBot`, a map of `Crew.BOT_FIELDS`). Fields that do not read (a provider
  not listed, an effort or a mode that is none) are answered at once with what there is. Otherwise the bot's dialog
  opens filled in, with a banner naming the session whose agent proposed it (`Crews.Proposal`); nothing is kept until
  the user presses Save, after changing what they like, and the agent is told what was kept (`described`), or that the
  user discarded it (Discard, Escape, the scrim, any `Harness.CloseDialog`: `Crews.discarded`). A proposed delete
  opens the same dialog as "Delete Bot?" with Delete and Keep. This holds in every mode, Auto included: the decision is
  in Lotuspad, not in the backend, so the tools run without the backend asking first. A proposal while another dialog
  is open is answered at once ("the user has another window open"). The call waits up to 30 minutes for the user
  (`CrewDesk.USER_SECONDS`). A bot an agent proposed keeps where it came from (`Bot.origin`, the session's title,
  `origin` in `bots.txt`), shown with a sparkle in the panel. `list_bots` ends with the providers a bot may run on and
  the models listed for each, the efforts and the modes, so an agent proposes ones that exist.
- **Own agent**: `Agents.crew` registers the tools (`Agents.CrewTools`) on the main agent, not its subagents, once;
  the caller is the session whose model asked (`RuntimeContext` session key → `owners`). `list_bots`,
  `session_status`, `save_bot` and `delete_bot` run without asking (the last two ask in Lotuspad's dialog); spawning
  and messaging ask unless the mode allows.
- **Claude Code and Codex**: `CrewServer`, an MCP server over Streamable HTTP on the loopback, started at the first
  run that wants it, one address per session (`http://127.0.0.1:<port>/mcp/<token>/<session>`, the token a random
  secret). It answers posted JSON-RPC with JSON: `initialize`, `ping`, `tools/list`, `tools/call`, and takes
  notifications; GET is refused (no event stream), a wrong token is 404. Claude Code gets `--mcp-config` with the
  server and `--allowedTools=` for the tools that do not need its asking (the two that read, and the two the dialog
  decides) (`ClaudeCode.crewFlags`); Codex exec gets
  `-c mcp_servers.lotuspad.url=…` and `default_tools_approval_mode="approve"`, since exec never asks and would refuse
  the call; Codex's app server gets the same as a thread's `config` overrides.
- Tried against the real tools: Claude Code 2.1.307 (haiku) and Codex 0.173 (exec and app server) list the bots and
  start a session through the server; without the approval mode Codex refuses `spawn_session` ("requires approval,
  but approval policy is never").

## Consequences

- An agent can split work over sessions the user sees and controls, each on the model chosen for it, and keep
  working while they run. The user answers a spawned session's questions in its tab.
- Spawned sessions are ordinary sessions: they are kept, restored, renamed and closed like any other. Who started
  them is kept with the workspace; a spawned session whose starter is closed can no longer be read by it.
- The crew tools add four schemas to each request of a crewed agent, and Codex runs them without asking.
- Not done: a spawned session's result is not pushed to the caller (it asks with `session_status`); there is no limit
  on how many sessions an agent starts.
- In Lotus Studio the bots are the same values (`domain.bots.Bots`, laws in `BotsLawsTest`) in the same format, kept
  in `~/.lotus-studio/bots.txt` (`infrastructure.bots.BotFile`); while Studio has no list of its own it reads
  Lotuspad's, and a list that does not read is never written over. The Agent view sidebar's Bots menu lists them,
  each with its model and effort, and New Bot…; a press opens `ui.bots.BotDialog` (name, what it is for,
  instructions, selects for provider, model, effort and mode, the worktree switch; Delete asks first), whose state is
  `domain.bots.Crew` (laws in `CrewLawsTest`); a new bot runs on the model in use. Shot `studio-bot-dialog`. The
  overview's Bots section (`ui.bots.BotRows`) shows each bot on a card with a switch that turns it off for the shown
  session and selects that give it another model or effort there alone, ↶ giving it its own again; the workspace file,
  now version 7, keeps them (`session-bot <place> <bot> <off> <effort|-> <model|->`, `Snapshot.bots`) and brings
  them back with the window (`BotsMessage.Overrides`). Shot `studio-agent-view-overview-bots`.
- Studio's crew: `infrastructure.bots.CrewDesk` is the `Crew` every provider gets (`Backends.crew`: Studio's own
  agent as tools, Claude Code and Codex through `CrewServer`, started at the first run that wants it). Each call is
  fired into the inbox as `BotsMessage.Asked` with a number of its own (`domain.bots.CrewCall`) and waits for
  `AnswerCrew` with that number: two minutes, or half an hour for a proposal; a call not answered in time is told so.
  `BotsHandler` answers through the pure `domain.bots.CrewRules` (laws in `CrewRulesLawsTest`). `spawn_session` opens
  the session in a tab of its own beside the one shown (`Agent.opened`), under its parent in the sidebar, and tells it
  the bot's instructions and the task (`AgentMessage.Tell`); a worktree bot's session waits for its worktree
  (`MakeWorktree`, `BotsMessage.TreeMade`) and then works there. A session a bot runs runs on that bot as its parent
  has it and in its worktree (`Crew.runsOn`, `Crew.root`, `RunAgent.on`, `AgentPort.run` with a model); its answers,
  steers and context go to the same folder. `save_bot` and `delete_bot` open the bot's dialog with the proposal
  (`Crew.Proposal`: who proposed it; a deletion shows Delete and Keep), and the call is answered with what the user
  did; a bot saved this way keeps the proposing session's title as its origin. The workspace file, now version 8,
  keeps the sessions bots run and their worktrees (`session-by <place> <bot> <parent>`, `session-tree <place>
  <folder>`). Shot `studio-bot-dialog-proposed`.
