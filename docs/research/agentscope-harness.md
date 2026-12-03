# The AgentScope backend: what it costs and what AgentScope already gives

> Vietnamese reader copy: [agentscope-harness.vi.md](agentscope-harness.vi.md). Keep both in sync in the same commit.

Lotuspad's own agent (the AgentScope backend, `lotus.agent.scope`) is AgentScope Java 2.0.5's `ReActAgent` with
our tools. AgentScope stays; the work is to use more of it, measured by what each request costs.

## Decisions (2026-12-04)

- **Measure first.** `TokenBench` (lotus-agent's tests, opt-in: `-Dlotus.tokenBench=true`) runs the backend
  against a stand-in for Anthropic's Messages API on the loopback address. The stand-in records every request and
  answers from a fixed script of eight steps over a copy of this repository: list, two searches, two whole-file
  reads, an edit, a command, an answer. It writes `target/token-bench.md`: each request's size, its system prompt,
  tools and tool results, what a prompt cache reads and writes, and the input billed (cache writes at 1.25, reads
  at 0.1, four characters a token). Every later change is measured the same way.
- **Prompt caching is on for Claude.** `Models.claude` sets `GenerateOptions.cacheControl(true)`. AgentScope's
  Anthropic formatter then marks the system prompt (the tools come before it, so they are cached with it) and the
  newest message, so each step reads what the step before wrote.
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

## Measured

The same script, before and after (`TokenBench`, 2026-12-04):

| | Input tokens over 8 requests | Billed as | Instructions per request | Tool results quoted |
|---|---|---|---|---|
| Before | 310,607 | 310,607 | 10,409 | 7 of 7 |
| After | 201,062 | 66,937 | 7,845 | 0 of 7 |

The session is 4.6 times cheaper. Most of what remains is the two whole-file reads that the script asks for, which
a real model would ask for in parts.

## What AgentScope 2.0.5 already has

`agentscope-harness` has been a dependency all along, and no code of ours used it. Its `HarnessAgent` wraps a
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

## Moving to HarnessAgent

1. Build `HarnessAgent` in place of `ReActAgent`, with every middleware off, our toolkit and our steering
   middleware. Nothing should change. `TokenBench` and `AgentsTest` must give the same results.
2. Point the workspace at `~/.lotuspad/agent/<hash of the folder>`, never inside the project. Our tools stay,
   since they carry checkpoints, hooks, language-server checks and the permission rules, so
   `disableFilesystemTools()` and `disableShellTool()` stay on.
3. Turn on tool-result eviction. Our `read_file` must then reach the eviction folder, or eviction writes into the
   project layer.
4. Turn on compaction with a cheaper model (`CompactionConfig.model`), and retire `Replay` and our summary once it
   keeps a session across a restart through `AgentStateStore`.
5. Memory: turn on `MemoryConfig` with the save tool asking the user (an approval card), and show MEMORY.md in
   Settings.
6. Skills, subagents, plan mode and MCP one at a time, each against its tests in `AgentsTest` and Lotuspad's.

Open questions:

- The project's own AGENTS.md or CLAUDE.md is not the workspace's AGENTS.md. Either keep `Agents.prompt` for it
  or pass it through `additionalContextFiles`.
- Whether `JsonFileAgentStateStore` under the workspace is how a reopened session should resume, so that a
  restart no longer needs the replay.

## Not done

- The OpenAI-compatible backend has no cache marks to set. Those services cache by prefix on their own, which the
  stable prefix now helps.
- Codex and Claude Code run their own loops. None of this changes them.
