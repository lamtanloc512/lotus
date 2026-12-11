# 111. Lotus Studio's agent: the engine's session as a value, a run through a performer

> Vietnamese reader copy: [0111-studio-agent-bridge.vi.md](0111-studio-agent-bridge.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-10
- **Status:** Proposed (step 17 of ADR 0110's roadmap, partly built)
- **Context:** Lotuspad's agent is one class, `Harness`, of 5,472 lines, and `HarnessView`
  beside it of 4,797: state, rules, commands and drawing together, with the agent reached through
  `AgentPort` and every message a subtype of one sealed `Pad.Msg`. Lotus Studio's layers (ADR 0110)
  separate those, and the agent is the largest feature to move, so its shape is decided once here.

## Decision

**The transcript is the engine's own value.** `lotus.agent.Session` already holds the items, the
phase and the usage, and `Session.apply(session, AgentEvent)` already folds an event into it, purely.
Lotus Studio keeps a list of those sessions and never copies their rules: a message carries the
event, the handler calls `apply`, and a tool card, a reply in progress or a stop are the engine's
doing. Copying them would have created a second set of laws to keep in step.

**A run is a request; its events come back through the inbox.** `RunAgent`, `AnswerAgent` and
`StopAgent` are values in `application.agent`, done by performers in `infrastructure.agent` on
`lotus.agent.scope.Agents` — one `Agents` per folder, closed when the container closes. A run
blocks until its turn ends or pauses, so it never runs on the UI thread; each `AgentEvent` it
reports is fired as an `AgentMessage.Event` through the CDI event bus, which `Inbox` queues and the
loop folds in order. Readiness is a message too (`AgentMessage.Readiness`), because a run is the
only place that can know it: a model named while the app runs must reach the composer without the
domain asking a port.

**What the user says and what the agent says are one stream.** The composer sends what is typed
(`Session.ask`, or `steer` while a turn runs); the approval card answers every waiting call at once
(`Session.answered`, then `AnswerAgent`); both write into the same session. The panel is the
editor's right-hand side, opened by the title bar's Agent/Editor switch and the status bar's
right-panel button, which until now said the view was not here.

**The engine is kept per folder and per model, and readiness follows the settings.** `Agents` bakes
in the model it was made with, so `SettingsAgent` keys its cache by the folder and the model the
settings name at that moment: naming another model in Settings reaches the next request without
restarting the window. An agent of a model no longer named stays until the window closes, because a
run that paused to ask must be answered by the agent that asked. Readiness is not re-asked by the
domain either: a reaction notices the settings naming another model, tells the composer, and asks
`ModelReady` — a request, so it is a performer that reads what the port says now.

**A folder's sessions are kept one file each, and come back with the window.** A session is a file
under `~/.lotus-studio/sessions/<hash of the folder>/<id>.session`, the text `SessionCodec` writes,
put in place whole by `AtomicFile`: one file per session, so a write touches nothing else, and a
crash leaves the old file or the new. The window file learns them in its version 5 — the ids in
order, the one shown, what is typed in each, and whether the agent's panel was open — and versions 1
to 4 still read, with no sessions. A folder that opens lists what its own folder holds
(`ListSessions`) and reads each session the window names by its id (`LoadSession`); a session
nothing was asked in has no file and comes back as the tab it was. A transcript is written when what
happened to it is a step (`SaveSession`) and never while text streams in, so a long reply is not
written word by word; closing a session forgets its file and what the engine remembered of it
(`DeleteSession`). The engine remembers a conversation under the folder and the session's id, which
are the same in every launch; one it no longer remembers is told the conversation as text
(`Replay`), so a request sent in a restored session runs with what was said.

## Consequences

- The domain stays pure and its laws are the engine's plus a few about sessions and drafts
  (`AgentLawsTest`, `ModelFieldsLawsTest`); the handler's laws are about what it asks and refuses
  (`AgentHandlerTest`).
- Writing the model's law showed the settings offer `xhigh` as the value of the extra-high effort,
  not `extra`: a setting that read back as medium. Both directions now name the offered value.
- The composer's model and thinking are read-only chips that open the AI settings: a per-session
  override would be a second place the engine's model comes from, and the engine takes one.
- The agent's own questions (`AskUserQuestion`), review, setup and MCP, and parity scenes remain, in
  that order, in the roadmap.
