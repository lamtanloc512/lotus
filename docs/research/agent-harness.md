# A desktop harness for a coding agent

> Vietnamese reader copy: [agent-harness.vi.md](agent-harness.vi.md).

Research for turning Lotuspad into a harness: a desktop app where a coding agent works in a folder while
the user watches, approves and reviews. December 2026.

## What existing harnesses do

| App | How it is built | What it shows |
|---|---|---|
| [OpenCode desktop](https://opencode.ai/docs/server/) | A client of `opencode serve`, a local HTTP server (Hono on Bun) with an OpenAPI spec at `/doc` and server-sent events (`/event`, `/global/event`); the terminal UI, the desktop app and the web client all talk to the same server | sessions, the conversation with tool calls, permission prompts, file changes |
| Claude Code desktop | The agent runs as a local process per session, in its own git worktree by default (redesign of April 2026) | parallel sessions in a sidebar, a review pane with line-level diffs |
| Codex app, Conductor | One isolated workspace and branch per agent; terminals, diffs, checks and pull requests per workspace | many agents at once, each with its diff |
| Threadlines, 1Code, Tessera, Tcode (open source) | Wrap existing agents (Claude Code, Codex, OpenCode, or any ACP agent) | diff previews, live tool execution, revert what an agent did |

Common to all of them:

1. **Sessions in a side list**, each with a title from its first request and a status (working, waiting
   for you, done).
2. **The conversation as a timeline**: the request, the agent's text, and a compact card per tool call
   (read, search, edit with `+n −m`, command with its output).
3. **Approval in the flow**: the agent stops before an edit or a command; the card shows what it will do
   (a diff, a command line) with Allow and Deny, and a mode that allows some actions without asking.
4. **Review as a diff**: every file the session changed, listed with its counts, opening to a diff.
5. **The agent as a separate engine**: the UI consumes a stream of events (text deltas, tool call start
   and end, results, approval requests) and sends back requests, answers and stop.

## Choosing the agent engine

The user asked for [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) (Alibaba's agent
framework; version 2.0.5 on Maven Central as `io.agentscope`). It fits: Lotuspad is Java, and AgentScope's
`ReActAgent` already has what point 5 needs:

- `streamEvents` returns a typed event stream close to AG-UI: `TextBlockDeltaEvent`, `ToolCallDeltaEvent`
  and `ToolCallEndEvent`, `ToolResultTextDeltaEvent` and `ToolResultEndEvent`, `AgentEndEvent`;
- a permission engine (`PermissionMode` DEFAULT, ACCEPT_EDITS, EXPLORE, BYPASS; allow, deny and ask rules)
  that pauses with `RequireUserConfirmEvent` and resumes with `ConfirmResult`s in the next message's
  metadata;
- `interrupt(userId, sessionId)` to stop a run, and per-session state keyed by `(userId, sessionId)`;
- models for Anthropic, OpenAI-compatible services, DashScope, Gemini and Ollama as extensions.

We tried AgentScope's higher-level `HarnessAgent` (workspace, sandboxed file system, memory, skills,
subagents) first and set it aside then: its file system writes into an overlay workspace unless set
up carefully, it wrote its own logs into the project folder, and it calls the model again after each run
to keep memory. For an editor whose point is "the agent edits your files, you review them", a plain
`ReActAgent` with our own tools that work directly in the folder was simpler and predictable.

Since 2026-12-04 the agent is built with `HarnessAgent` again, set up so that none of those happen: its
workspace is outside the project and the project is read-only beneath it, the transcript (the log) and
memory are off, and our tools stay. It takes the state store, eviction of large results and AgentScope's
compactor as a guard; see `agentscope-harness.md`, "On HarnessAgent".

## What we built

- `lotus.api`: `Cmd.stream` (a command that emits messages as it goes, for the agent's events) and
  `Axis.STACK` (layers, for dialogs).
- `lotus-agent`: a pure session model (`AgentEvent`, `Session` with `apply`, `FileChange`, a Myers line
  `Diff`), all with laws, and `lotus.agent.scope.Agents`, the AgentScope bridge with `ProjectTools`
  (`read_file`, `list_files`, `glob_files`, `grep_files`, `write_file`, `edit_file`, `multi_edit`, `execute`) that report
  each file's text before and after a write, and `WebTools` (`web_fetch`: one GET of an http or https page,
  text only, 2 MB read at most; HTML goes through the pure `HtmlText`, the decisions are the pure `WebPages`).
  `web_fetch` sends an address off the machine, so it is in neither the read-only nor the edit set and the
  allowed-command patterns do not apply to it: Ask and Edits modes ask, Plan mode refuses, Auto mode runs it.
  The client never follows a redirect by itself: the tool follows at most 5, each checked (http or https, never
  https down to http, no user name or password, no step from a public host to a loopback, link-local, private or
  any-local address, and only the approved URL's own host and port or its http to https upgrade); a redirect to
  another host ends the fetch with a message telling the model to fetch it with its own call, which the user then
  approves. One deadline covers every hop. DNS rebinding is not guarded against.
  Cards read a call's JSON input with `lotus.agent.Json` (a strict reader, top-level object only, the last duplicate
  key wins, keys compared unescaped), the way the tool reads it; an input that is not valid JSON is shown as raw text.
- Lotuspad: an Agent view (sessions and changes in a collapsible side panel, the conversation with tool
  cards and approval cards, a composer with the mode and Stop) beside the Editor view; files and diffs open
  in a dialog over the conversation, with Open in Editor.

## Sessions on disk

Each session is one file, `~/.lotuspad/sessions/<launch>-<id>.session` (`<launch>` is the start time and a
random suffix of that run of Lotuspad, because every run numbers its sessions from `s1`). The text comes from
`lotus.agent.SessionCodec` (pure, no dependency): lines of tab-separated fields, a backslash escape for tab,
line breaks, other control characters and unpaired surrogates, and a first line `lotus-session<TAB>1` with the
format version. Head: `id`, `title`, `root`, `saved`, `phase`, `reply`, `mode`, `usage`, the counts of items and
changes; then one `item` line per transcript item and one `change` line per changed file (path, text before,
text after); then `end`. Decoding gives a `Result`: a file from a newer Lotuspad, a cut file and any other
damage are an error with the line, never an exception. The History menu reads only the head.

Law: `decode(encode(s))` is `s`, except that a session saved while working or waiting for an answer comes back
idle, its open calls failed and a notice at the end saying the run did not finish (`Session.interrupted`):
nothing is running after a restart. A session is written (temporary file, then an atomic move) when a turn ends
or pauses for approval, when a request is sent, and on quit for sessions still working; never for streamed
text. A session with no request is not written. Deleting a session deletes its file.

The model does not remember a reopened session (the AgentScope memory and the Codex thread are kept in
memory), nor one rewound to an earlier request: the conversation shows one line saying so, and the next request
goes out with the conversation so far in front of it (`lotus.agent.Replay`), so either backend picks it up.

Claude Code is a third backend: Lotuspad drives the user's own `claude` program through its stream-json protocol,
one process per session, and its questions become approval cards. The design, the permission protocol and what
does not apply inside Claude Code are in [claude-code-backend.md](claude-code-backend.md).

## Steering

A request written while the agent works goes into the running turn (task 8.1): the model reads it at its next
step instead of after the turn. The design rests on three things.

- **The model.** `Session.steer(text)` adds a `Session.Steer(id, text, delivered=false)`: it is always among the last
  items (what the turn does meanwhile goes before it) until `AgentEvent.Steered(id)` marks it, and every steer sent
  before it, read; it then stays where it stands. A steer is part of the turn it was sent into, so it starts no turn
  of its own (the plan card, checkpoints and the turn's end look past it). `Session.end(s, finished)` takes the
  unread ones out of the transcript, in order (`Session.Unsent`); `Session.withdraw(id)` takes back a refused steer
  and the ones after it. Laws (`SteeringLawsTest`, jqwik over any sequence of sends, answers, reads and agent events
  in a turn): a steer is in exactly one place (read in the transcript, waiting, refused, or given back by the end),
  so it is never lost and never read twice; the order of steers is kept in each of those places; the end gives back
  exactly what was waiting; reading twice changes nothing. The session file (format 5) keeps a read steer as an
  `item steer` line and never writes an unread one: like the queue, it is the user's words in flight.
- **The port.** `AgentPort.steer(root, session, id, text)` answers whether the backend took the steer into the turn.
  Lotuspad asks about one steer at a time per session (`Harness.Layout.sending`), so a backend gets them in the order
  sent; a refusal sends that steer and every later one to the end of the queue; when the turn ends, unread steers go
  first in the queue (finished or failed) or back into the composer (stopped), `Harness.ended`, with its laws in
  `SteerEndLawsTest`. A backend never keeps a steer it took for a later turn, so what the turn did not read is the
  caller's to send.
- **The backends.**
  - Codex's app server: `turn/steer` with `threadId`, `expectedTurnId` and the input, and the steer's id as
    `clientUserMessageId`. The schema of codex-cli 0.173.0 (`codex app-server generate-json-schema`) gives the answer
    (`TurnSteerResponse { turnId }`) and the errors (`activeTurnNotSteerable` with `NonSteerableTurnKind` review or
    compact, an `expectedTurnId` that is not the active turn, no active turn); the input comes back as a
    `userMessage` thread item whose `clientId` is that id, and that `item/started` is the `Steered`. A real run
    (three `sleep 3` commands, a steer during the first) showed the item right after the answer, while the command
    still ran, and the model's final sentence carried the code word the steer asked for. `codex exec` cannot be
    steered.
  - Claude Code 2.1.307: a second `{"type":"user","uuid":…}` line on the input of the running `claude -p` process.
    Measured (see below): Claude Code takes it in at the next tool boundary, inside the turn, and writes
    `command_lifecycle` lines for that uuid (`queued` when read, `started` when the model takes it in, `completed`);
    `started` is the `Steered`. A steer the turn ends before taking in is run by Claude Code as a turn of its own right
    after the `result`, so the run goes on into that turn instead of ending (else it would run twice). Stop first
    sends `cancel_async_message` for each unread steer (`cancelled: true`, and no turn runs for it), then the interrupt;
    without the cancel, Claude Code runs it after the interrupt (`still_queued`).
  - AgentScope 2.0.5: a per-session inbox, drained by a middleware (`MiddlewareBase.onReasoning`) before each
    reasoning step into the conversation (this call's input and the agent state's context, so later steps keep it),
    then `Steered`. The `Hook` and `PreReasoningEvent` API is marked for removal in 2.0.5, so a middleware is used. A
    steer that arrives during the last step stays unread: the inbox is closed when the run ends and Lotuspad sends it
    as the next request.

What Claude Code does with a second user line was measured with the real `claude` 2.1.307 binary and Lotuspad's own
flags (`ClaudeCodeRealTest.aSteerReachesTheModelMidTurn`), against a stand-in model server on localhost
(`-Dlotus.claudeBaseUrl`), because the account at hand had no credit for a real model call. The stand-in asked for
three `sleep 3` Bash calls one by one and logged each request. The steer was written right after the first
`tool_use`; the second model request already held it, after the first `tool_result`, as "The user sent a new message
while you were working: …", and Claude Code's output was:

```
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"queued",…}     (as the steer was read)
{"type":"user","message":{"content":[{"tool_use_id":"toolu_1…","type":"tool_result",…}]},…}
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"started",…}    (before the second model call)
{"type":"assistant",…"tool_use"… "sleep 3" …}                                    (calls 2 and 3 follow)
{"type":"command_lifecycle","command_uuid":"66dc95a1-…","state":"completed",…}
{"type":"result","subtype":"success",…}
```

A steer written after the last `tool_result` (the model's final call under way) got `queued`, then the turn's
`result`, then `started` and a second turn with its own `result`. A steer followed by an interrupt got
`still_queued: [uuid]` and ran as a new turn after it; with `cancel_async_message` first it got `cancelled` and
nothing ran.

Checkpoints: the first change a request makes to a file keeps the file's text before the request in the session
(`Session.Checkpoint`). "Revert" under a request puts every file changed from there on back and removes the
transcript from there; where the user edited a file since, only the agent's changes are undone (`Merge.three`).
The diff dialog accepts or rejects each hunk (`FileChange.accept`, `reject`).

Commands that change files (`sed -i`, `git checkout`, a code generator) reach the change list: the folder is
listed before and after each command (`FolderSnapshot`), and a file's text before comes from `git stash create`
(the working tree as a commit, untouched); a changed file git does not track is named in the tool's output but has
no diff. Not yet: one agent runs at a time per folder; no git worktrees.
