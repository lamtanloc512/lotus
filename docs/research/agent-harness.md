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
subagents) first and set it aside for now: its file system writes into an overlay workspace unless set
up carefully, it wrote its own logs into the project folder, and it calls the model again after each run
to keep memory. For an editor whose point is "the agent edits your files, you review them", a plain
`ReActAgent` with our own tools that work directly in the folder is simpler and predictable.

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

Checkpoints: the first change a request makes to a file keeps the file's text before the request in the session
(`Session.Checkpoint`). "Revert" under a request puts every file changed from there on back and removes the
transcript from there; where the user edited a file since, only the agent's changes are undone (`Merge.three`).
The diff dialog accepts or rejects each hunk (`FileChange.accept`, `reject`).

Commands that change files (`sed -i`, `git checkout`, a code generator) reach the change list: the folder is
listed before and after each command (`FolderSnapshot`), and a file's text before comes from `git stash create`
(the working tree as a commit, untouched); a changed file git does not track is named in the tool's output but has
no diff. Not yet: one agent runs at a time per folder; no git worktrees.
