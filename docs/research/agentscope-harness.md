# The AgentScope backend: what it costs and what AgentScope already gives

> Vietnamese reader copy: [agentscope-harness.vi.md](agentscope-harness.vi.md). Keep both in sync in the same commit.

Lotuspad's own agent (the AgentScope backend, `lotus.agent.scope`) is AgentScope Java 2.0.5's `HarnessAgent`
around a `ReActAgent`, with our tools. AgentScope stays; the work is to use more of it, measured by what each
request costs.

## Decisions (2026-12-04)

- **Measure first.** `TokenBench` (lotus-agent's tests, opt-in: `-Dlotus.tokenBench=true`) runs the backend
  against a stand-in for Anthropic's Messages API on the loopback address. The stand-in records every request and
  answers from a fixed script of eight steps over a copy of this repository: list, two searches, two whole-file
  reads, an edit, a command, an answer. It writes `target/token-bench.md`: each request's size, its system prompt,
  tools and tool results, what a prompt cache reads and writes, and the input billed (cache writes at 1.25, reads
  at 0.1, four characters a token). Every later change is measured the same way.
- **Prompt caching is on for every model** (2026-12-04, `Caching`). Every provider caches a prompt's start it saw
  lately; what differs is what the request must say for it:
  - `MARKS`: Anthropic, OpenRouter, and any OpenAI-compatible gateway serving a Claude model cache only up to
    `cache_control` marks. `GenerateOptions.cacheControl(true)`: AgentScope's Anthropic formatter marks the system
    prompt (the tools come before it, so they are cached with it) and the newest message; its OpenAI formatter puts
    the same marks on content parts.
  - `KEYED`: OpenAI's own API caches by itself and routes requests with the same `prompt_cache_key` to one cache;
    each request carries the folder's key (`Caching.key`: `lotus-` and 16 hex digits of a SHA-256 of the path, so
    the folder's name does not leave the machine).
  - `AUTOMATIC`: DeepSeek, Groq, local servers, and the backends that run themselves (Codex, Claude Code) cache a
    repeated start with nothing asked.
  In every case the start of the prompt stays the same from step to step. `CachingLawsTest` checks the bodies a
  stand-in server receives for each kind.
- **Tool results are plain text.** AgentScope's default converter writes a tool's `String` as a JSON string. Every
  line break, tab and quote was escaped, which cost tokens and made an `old_string` copied from a read harder to
  match. Every tool of ours says `converter = PlainText.class`. `Agents.PLAIN` lists those tools, so only another
  tool's output (an MCP server's) is unquoted for the card.
- **Budgets say what they left out.** One instructions file in the prompt is at most `Agents.MAX_RULES` (32,000
  characters, about 8,000 tokens), and a nested one at most `ProjectTools.MAX_RULES` (16,000). Each is cut after
  a whole line, with `[Cut: lines 1-n of m shown. Read the rest with read_file, path p, offset n+1.]` (`Cut`, a
  pure value with laws in `CutLawsTest`). Before, the cut fell mid-sentence and said nothing. `read_file` gives at
  most `MAX_READ` (50,000 characters) and always says the lines shown and where to read on. `grep_files` stops at
  200 matches or 20,000 characters and says so, and cuts a matched line at 300 characters.

## Compaction in the background (2026-12-04)

- **When.** A turn that ends with the context at the model's share is summed up: 40% for a strong model, 80% for
  the others (`lotus.agent.CompactAt`; a model is strong by its name: `opus`, `fable`, `o1`, `o3`, `pro`, `ultra`,
  the `gpt-5` and `grok-4` families, unless a word makes it light: `mini`, `nano`, `lite`, `flash`, `haiku`,
  `fast`, `small`, `instant`, `turbo`). A strong model reads a long context well but each step of it costs most, so
  it is summed up early. Both shares are settings (Settings, the agent's page; `agent.compactStrong` and
  `agent.compactOther` in the prefs), between 10 and 95. No window known, no compaction.
- **In the background.** The summary is one call without tools (`AgentPort.summarize`) made while the session goes
  on; nothing waits for it. It covers the items up to the moment it was asked for, never the steers not read yet.
- **The user chooses.** When it is ready, a card in the chat says so, with the context's share, the summary's size,
  Use the summary, Keep the full conversation and Read the summary. A summary the user asked for (Compact
  Conversation, `/compact`) goes in at once. One taken in goes where the conversation stood when it was asked for
  (`Session.summedUp`), so what was said since stays after it; the model forgets the session and the replay starts
  at the summary. A summary goes in only while the session is idle and only while the items it covers are still the
  session's first (a rewind drops it). Kept conversation: nothing is offered again until the context has grown by
  10% of the window (`Compaction.STEP`). At 95% (`FORCE`) a waiting summary goes in without asking.
- **Changing one's mind.** A kept conversation keeps its summary at hand, in a quiet card under the conversation
  with Use the summary and Read the summary (`Declined.kept`); the card's close button lets it go. The last summary
  taken in has Go back to the full conversation while the session is idle (`Compaction.undo`): it leaves the
  transcript, the model forgets the session again, so the next request replays the conversation without it, and it
  is kept at hand as if the user had kept the conversation, with no new summary before the context passes the
  model's share by a step.
- **Pure.** `lotus.pad.Compaction` is the state machine (`Idle`, `Running`, `Ready`, `Declined`) with its laws in
  `CompactionLawsTest`; the thresholds' in `CompactAtLawsTest`.

## What a request carries (2026-12-04)

The context view (palette: Show What a Request Carries; the context ring's popover: What it carries) is a table of
everything one message takes with it, grouped: system prompt, instructions, memory, skills, subagents, slash
commands, tools, MCP servers, plugins and hooks, and the conversation. Each row says where it comes from, when it is
sent (every request, the next request only, when the agent reads it, never) and about how many tokens it is (four
characters a token). `lotus.agent.Context` is the value (laws in `ContextLawsTest`: groups lose nothing, sums count
only what is measured and sent). Per backend:

- AgentScope (`Agents.carried`): measured from what it really sends: the harness's prompt, the user's and the
  project's instruction files as cut, the skills' and subagents' listing, each tool's schema, each MCP server's tools
  (learned when it connects), hooks; a skill's body, a subfolder's rules and the custom commands as read on use.
  Memory: none, said so.
- Claude Code (`ClaudeCode.context`): its memory files (`~/.claude/CLAUDE.md`, the project's `CLAUDE.md`,
  `.claude/CLAUDE.md`, `CLAUDE.local.md`) with their sizes, and the names its `system/init` line lists (tools, MCP
  servers with their state, slash commands, agents, skills, plugins; `ClaudeEvents.Listed`). Its prompt and schemas
  are its own, so not measured, and the total says it is a lower bound.
- Codex (`Codex.context`): `$CODEX_HOME/AGENTS.md`, the project's `AGENTS.md`, and the MCP servers its
  `config.toml` names.

The session adds its last summary, the conversation since it (said to be sent again when the model forgot it), the
steers not read yet and the pictures the newest request mentions.

## Measured

The same script, before and after (`TokenBench`, 2026-12-04):

| | Input tokens over 8 requests | Billed as | Instructions per request | Tool results quoted |
|---|---|---|---|---|
| Before | 310,607 | 310,607 | 10,409 | 7 of 7 |
| After | 201,062 | 66,937 | 7,845 | 0 of 7 |

The session is 4.6 times cheaper. Most of what remains is the two whole-file reads that the script asks for, which
a real model would ask for in parts.

## What AgentScope 2.0.5 already has

`agentscope-harness` was a dependency before any code of ours used it. Its `HarnessAgent` wraps a
`ReActAgent` (the same `stream` of events, the same `RequireUserConfirmEvent` for approvals) and adds middleware.
Each piece can be turned off on its own (`disableCompaction()`, `disableFilesystemTools()`, ...).

| Ours | AgentScope's |
|---|---|
| `Replay` and our own compaction (`AgentPort.summarize`) | `CompactionMiddleware` (`CompactionConfig`): runs at the model's window less 20,000 tokens, keeps a tail, prunes old tool results first, and can use its own model |
| Nothing for a huge result | `ToolResultEvictionMiddleware`: a result over 80,000 characters is written to the workspace and replaced by its first and last 2,000 with the path to read |
| `Agents.prompt` reads AGENTS.md or CLAUDE.md | `WorkspaceContextMiddleware`: the workspace's AGENTS.md, MEMORY.md and knowledge, with a token budget for memory |
| No memory | `MemoryConfig`: a daily ledger, merged into MEMORY.md; `memory_search`, `memory_get`, `memory_save` tools |
| `SkillFiles` and the `skill` tool | `HarnessSkillMiddleware` and skill repositories |
| The `task` tool, `Skills.AgentDef` | `SubagentsMiddleware`, `task` and `task_output`, background tasks |
| `todo_write` | `enableTaskList()` |
| Plan mode by refusing writes | `PlanModeMiddleware` with `plan_enter`, `plan_write`, `plan_exit` |
| `McpServers` and `Agents.connect` | `tools.json` and `McpServerRegistrar` |
| Sessions written by `SessionCodec` only | `TranscriptStore` and `AgentStateStore`: what the model saw, per session |
| `Resilient` | `maxRetries`, `fallbackModel` |

Where AgentScope puts things: a *workspace* (`.agentscope/workspace` by default) holds AGENTS.md, MEMORY.md,
`memory/`, `skills/`, transcripts and evicted results. The project is a second layer under it
(`LocalFilesystemSpec.project(path).projectWritable(true)`, `ProjectAwareOverlay`): reads look in the workspace
first, then the project, and writes go to the project.

## On HarnessAgent (2026-12-04)

Lotuspad's agent is built with `HarnessAgent` (`lotus.agent.scope.Harness`), which wraps the same `ReActAgent`.
Of the harness it takes three things; the rest stays Lotuspad's own.

What the builder needed, read from the 2.0.5 sources:

- Every part is off but the three: its file, shell and web tools (`disableFilesystemTools`, `disableShellTool`,
  `disableWebTools`; ours carry checkpoints, hooks, language-server checks and the permission rules), memory
  (`disableMemoryTools`, `disableMemoryHooks`), the transcript, the workspace context, `@path` expansion, skills,
  subagents, `tools.json`, its compaction middleware, and tracing (`enableAgentTracingLog(false)`; it is on by
  default).
- The `wait_async_results` tool is always registered and cost 376 tokens a request; it is removed after `build()`.
  `InboxMiddleware` cannot be turned off and finds nothing to read.
- A state store is always passed: without one the agent writes to `~/.agentscope/state`
  (`disableSessionPersistence()` does nothing).
- The workspace is `~/.lotuspad/agent/<Caching.key(root)>`, never inside the project; the project is the
  read-only lower layer (`LocalFilesystemSpec.project(root).projectWritable(false)`) and the isolation scope is
  `AGENT`, so the harness's paths carry no user prefix. With `projectWritable(true)` its transcript was written
  into the project folder, which fits the logs found there when `HarnessAgent` was first tried.
- `build()` copies the toolkit: MCP tools are registered before it, and `Agents.connect` builds again after.

What it gives:

1. **A conversation the model keeps** (`Memories`). Each session's conversation is AgentScope's
   `JsonFileAgentStateStore` under `~/.lotuspad/agent/state`, named by the session's key: the name of the file
   Lotuspad keeps the session in, the same in every launch. A restart, a new model or effort, and a folder's agent
   dropped past `ScopeAgents.MAX_FOLDERS` now leave the model with the exact conversation, tool results included;
   before, a restart handed back at most 40,000 characters of text with each tool as a name and an outcome, and the
   others lost the conversation silently. `AgentPort.run` takes the key and, when Lotuspad believes the model
   forgot, the replay; the agent sends the replay only when it remembers nothing under the key
   (`Memories.message`), so a conversation never reaches the model twice. Forgetting (a rewind, a summary taken
   in or undone, a turn Stop had to cut) moves the key on to a new generation, written in
   `~/.lotuspad/agent/forgotten/<key>`, and deletes the older ones: a cut turn that writes late writes where
   nothing reads, and a forgotten conversation stays forgotten after a restart. Deleting a session deletes what it
   kept (`AgentPort.discard`). A new request in a session left asking (Lotuspad quit, or Stop) refuses the
   unanswered calls first (`Agents.UNANSWERED`); without it the agent refused every later request. The command line
   keeps nothing between runs. Codex and Claude Code are unchanged: they are sent the replay.
2. **Large results leave the context** (`ToolResultEvictionMiddleware`). A tool result over `Harness.EVICT_AT`,
   32,000 characters, is written to `<workspace>/large_tool_results/lotus/<call>-<hash>`, and the model reads its
   first and last 2,000 characters and the path. The size is above what our tools return as asked by default
   (`execute` 30,000, `grep_files` 20,000, `web_fetch` 20,000; `read_file` is never evicted), so what leaves is an
   MCP server's result, a page fetched with a larger `max_chars`, a background command's 64 K tail, a subagent's
   long answer. `read_file` reads `large_tool_results/...` from the workspace when the project has no such file,
   and nothing else outside the project. The chat's card still shows the whole output.
3. **A guard for a turn that outgrows the window** (`WindowGuard`). Before a step whose request would reach
   `Harness.guardAt` tokens, AgentScope's `ConversationCompactor` sums the conversation up to that step into one
   message and keeps the latest steps (2,000 to 8,000 tokens), with no memory flush and nothing written; the chat
   says so (`Agents.GUARDED`). The size is the model's share (`CompactAt`) of the window or 20,000 below the
   window, whichever is larger, and none when the window is not known, so it never runs where Lotuspad's offer of
   a summary at the turn's end does the work. It is counted as `CompactAt` counts: the backend's count of the last
   request plus what joined since at four characters a token. AgentScope's `CompactionMiddleware` is not used: it
   counts the conversation alone at 2.5 characters a token, so where a token is four characters its default
   trigger (the window less 20,000) falls near 56% of a 200,000-token window, below the 80% at which Lotuspad
   offers a summary; its emergency recovery
   only runs through `call()`, not `streamEvents()`; and its prune step rewrites old results every few steps.

The prune step was measured anyway (a 28-step script of 18 broad `grep_files` and 8 listings, with the cache marks
counted): it cut the input sent from 1,909,977 to 1,096,403 tokens but raised the input billed from 310,852 to
374,707, since each prune rewrote the cache from the first pruned result (about 30,000 tokens written at 1.25 each
time). It is off.

`TokenBench` (8 steps): 7,871 system and 1,827 tool tokens per request before and after each of the four steps
(`wait_async_results` would have added 376). The input billed was 67,655 tokens before, then 67,690, 67,694, 67,658
and 67,718; the script reads this repository's own files, so the totals move a little with them, and no result of
it is large enough to leave the context or near the window.

Not taken, and why:

- Memory (`MEMORY.md`, its tools, the flush after each call): a new feature, with a model call after each run; it
  needs a way for the user to see and approve what is kept.
- `WorkspaceContextMiddleware`: it names tools Lotuspad does not have, puts the session id in the system prompt
  and has none of `Cut`'s notices; `Agents.prompt` stays.
- AgentScope's skills, subagents, plan mode, task list and `tools.json`: ours carry the permission rules, the
  events the chat shows and the user's settings; each would be a change of its own with its tests.
- `Replay` stays for what the store does not have: sessions saved before this change, rewinds and summaries,
  Codex and Claude Code.

Open:

- A session moved from Codex or Claude Code back to Lotuspad's agent in one launch is not sent the turns it missed;
  as before, the agent has what it was told.
- After a turn Stop had to cut, the model starts afresh, as before, with a note in the chat; Lotuspad does not send
  the replay then.

## Not done

- Codex and Claude Code run their own loops and cache by themselves; Lotuspad's compaction and the context view
  reach them, the token budgets do not.
- The context view's sizes are an estimate (four characters a token), not a tokenizer's count; the model's own
  count of the window stays in the ring.
