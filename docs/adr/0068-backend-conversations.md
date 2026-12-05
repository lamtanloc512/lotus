# 68. A backend's own conversation

> Vietnamese reader copy: [0068-backend-conversations.vi.md](0068-backend-conversations.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** [0009](0009-sessions-on-disk.md) made a reopened session's next request carry `Replay`, because
  Claude Code's id lived only in the running process and Codex's thread only in a map: a launch later, both were
  told the conversation again while their backend still had it. [0033](0033-sub-agents.md) showed a sub-agent as its
  own conversation, but Claude Code reports a `Task` through its call's result, which left the card without the
  report and a replay without it too.

## Decision

A session keeps the id the backend that runs it knows the conversation by, so a later launch carries the conversation
on instead of being told it again. **`Session.Backend(name, id)`** is a component of `Session` (`Backend.NONE` when no
backend knows it; `known()` when both are non-empty), beside the usage and the mode, and every copy of a session keeps
it. **`AgentEvent.Backend(name, id)`** reports it as the backend says it; an empty `id` says the backend lost the
conversation, and Lotuspad then marks the session reopened so the next request tells it the conversation. The names are
the provider's own, `ClaudeCode.NAME` and `Codex.NAME`.

**`Outgoing(request, replay, backend)`** is what a request sends. `text()` is the replay when the caller gave one, else
the request, so a backend that has no memory of the conversation always reads it; `backend()` names the conversation the
backend may resume, and a backend that knows it reads the request alone. `AgentPort.run` takes one `Outgoing`, and
`AgentPort.backend()` names the port's own backend, so the pad can tell another backend's conversation from its own.
`Harness.send` builds it: the replay when the session was reopened, rewound or summed up, and the session's backend only
when its name is the port's. A session another backend ran last is told the conversation too, and what the port kept
of it is forgotten first, since it misses the other's turns: `Session.runBy(name)` names the backend a request goes to
(Lotuspad's own agent is `Agents.NAME`, with no id), and `Session.ranElsewhere(name)` says another one ran it.
`Session.forgotten()` is that backend dropped, used where a summary or an undone summary
makes the conversation new; `Session.rewind` drops it, and the engine forgets its own copy (`AgentPort.forget`).

The engines resume by it. Each picks the conversation with **`Outgoing.resumes(name, heard)`**, a pure function: what
the engine heard in this launch, else the id `out` names when it is the engine's; nothing when a replay comes with no
conversation of the engine's named, since the caller then knows none holds it (switched, rewound or summed up), and the
engine drops its own copy and the process holding it. A process that holds a conversation is sent the request alone, a
new one `text()`. `system/init`, `thread.started`, `thread/start` and `thread/resume` report the id as
`AgentEvent.Backend`, sent only when it changes.

A conversation the backend no longer has costs the user nothing: the turn goes on in a new conversation sent `text()`.
Claude Code's "No conversation found with session ID", in a result or as the last line on its error stream when it ends
with none (`ClaudeCode.stale`, `afresh`); `codex exec resume` ending before it starts the thread (`Codex.attempt`); and
`thread/resume` refused, after which the text is chosen once the thread is open (`CodexServer.open`). Each reports
`AgentEvent.Backend` with no id, then the new one, and a note.

**`SessionCodec` format 7** writes the backend: a `backend name id` line in the head, two fields on a `subagent` item
for its own session, and `name id` at the end of a `head` block line. Formats 6 and older read with no backend, so a
session saved before this reads and its next turn is told the conversation as it used to be.

**A sub-agent's report** is kept from the call that ran it: when the call ends `DONE` and the sub-agent's own conversation
has no reply of its own, its result is applied as a `Session.Reply` under `Session.REPORT` (`Session.reported`), and
Claude Code's background end (`task_notification`) does the same with its summary, through the same check. So the card shows what the sub-agent
reported, and `Replay`'s "Its answer:" carries it to a model that forgot it. A sub-agent that spoke for itself keeps its
own words.

Laws: `SessionCodecLawsTest` (every session with a backend round trips; a block names the backend it ends with; format 6
reads with none), `OutgoingLawsTest` (the replay stands in for the request; `resumes` keeps what was heard unless a replay says it is
gone; a session run by a backend names it, and only another backend's run says it ran elsewhere),
`SubAgentLawsTest` (a Task's result is the report of a sub-agent that said nothing, and reporting it twice, or again at
the task's end, says nothing new), `ClaudeCodeTest` (the id is reported, a session read back resumes it and the request
goes alone, a new conversation is given the replay, a lost one goes on in a new one told the replay, a replay with no
conversation named starts a new one), `CodexTest` and `CodexServerFaultsTest` (a lost thread is replaced by one told the
replay), `ResumeTest` (the pad's request carries the id, carries the
conversation when the backend lost it, and when another backend ran the session last, once).
