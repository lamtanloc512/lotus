# Claude Code as an agent backend

> Vietnamese reader copy: [claude-code-backend.vi.md](claude-code-backend.vi.md). Keep both in sync in the same commit.

Lotuspad can run its agent on Anthropic's Claude Code command line (`claude`), so someone with a Claude plan (Pro, Max) uses it the way Anthropic allows. Anthropic does not let third-party apps sign in with a Claude.ai account or use its OAuth token. Lotuspad never reads that token. It starts the `claude` program the user installed and signed in (`claude auth login`), and Claude Code calls the model itself. This is the third backend, beside AgentScope's `ReActAgent` with Lotuspad's own tools and OpenAI's Codex.

## Shape

| Piece | Where | Kind |
|---|---|---|
| `ClaudeEvents` | `lotus.agent.claude` | pure reader: one stream-json line into events |
| `Control` | `lotus.agent.claude` | pure codec for the control protocol (questions, answers, mode, interrupt) |
| `ClaudeCode` | `lotus.agent.claude` | engine: one process per session, its reader threads, the turn's state |
| `AgentSettings.Provider.CLAUDE_CODE` | `lotus.agent.scope` | kept in `agent.properties` as `provider=claude_code` |
| `ScopeAgents` | `lotus.pad` | the `AgentPort` sends a session to `ClaudeCode` when the provider is Claude Code |
| Settings, Model page | `lotus.pad` | the provider, its sign-in, models and effort |

The session model (`lotus.agent.Session`) sees only `AgentEvent`s. Nothing of Claude Code's JSON reaches it.

## The process

Each Lotuspad session keeps one long-lived process:

```
claude -p --input-format stream-json --output-format stream-json --verbose \
       --permission-prompts host --permission-mode <mode> [--model <m>] [--effort <e>] [--resume <id>]
```

A request is one line on its input, `{"type":"user","message":{"role":"user","content":"..."}}`. `ClaudeCode.run` reads the output until the turn's `result` line or a question, then returns. No process starts per turn.

`--bare` is never passed. It skips the OAuth sign-in and wants `ANTHROPIC_API_KEY`.

The `system/init` line carries Claude Code's `session_id`. When the process ends (Stop, a crash, another model, effort or folder), the next request starts it again with `--resume <session_id>`, so Claude Code keeps the conversation. A mode change goes to the running process as a `set_permission_mode` control request. `forget` (after a rewind or a compaction) drops the id, and the next request starts a new Claude Code session.

Across a restart of Lotuspad the id is not kept. A reopened session gets Lotuspad's replay of the conversation (`lotus.agent.Replay`), as with the other backends. Resuming Claude Code's own session as well would put the conversation in front of the model twice.

## What a line means

`ClaudeEvents.parse(line, root)` never throws. An unknown type, an unknown field or a field of another shape means nothing (laws in `ClaudeEventsLawsTest`).

| Line | Events |
|---|---|
| `system/init` | `Started(session_id, model)` |
| other `system` lines (the user's hooks, status) | none |
| `assistant` text, thinking | `Text`, `Thinking`, one block each, id `uuid:index` |
| `assistant` tool_use | `ToolCall` under Lotuspad's tool name, `path` relative to the folder |
| `assistant` TodoWrite | `Todos` (the plan card), no tool card |
| `assistant` ExitPlanMode | its plan as `Text` |
| `assistant` usage | `Usage(input + cache creation + cache read, 0)` |
| `assistant` with model `<synthetic>` | none: Claude Code's own words about an API error |
| `user` tool_result | `ToolResult` (`is_error` is FAILED); `tool_use_result.originalFile` gives `Edited`, the file's text before |
| `result` | `Done(output tokens)`, or `Failed("Claude Code: " + result)` when `is_error` |
| `control_request` can_use_tool | `Asked` |
| `control_cancel_request` | `Cancelled` |
| any other `control_request` | `Request`, which the runner refuses |
| `control_response` | `Answered` |

Tool names: `Read` is `read_file`, `Write` is `write_file`, `Edit` and `NotebookEdit` are `edit_file`, `MultiEdit` is `multi_edit`, `Bash` is `execute`, `Grep` is `grep_files`, `Glob` is `glob_files`, `LS` is `list_files`, `WebFetch` is `web_fetch`, `WebSearch` is `web_search`, `Task` and `Agent` are `task`. `mcp__server__tool` becomes `server.tool`. Claude Code's inputs already use the keys Lotuspad's cards read (`command`, `url`, `pattern`, `old_string`, `new_string`, `content`, `edits`), and `path` is added from `file_path`.

An error result is an error. With the account this was checked on, a request ended with an assistant message from model `<synthetic>` saying "Credit balance is too low" (`"error":"billing_error"`, `"is_api_error_message":true`) and a `result` with `is_error: true` and the same text. Lotuspad shows no reply and ends the turn with the error notice "Claude Code: Credit balance is too low".

## Permission prompts

With `--permission-prompts host`, Claude Code asks the host before a tool its permission mode does not allow. The protocol is the one the Claude Agent SDK speaks over stdio. It was read from the 2.1.307 binary (the request and response schemas and the code that writes them). A real question could not be observed, since the account had no credit.

```
claude → {"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool",
          "tool_name":"Bash","input":{"command":"ls"},"tool_use_id":"toolu_1",
          "display_name":..., "description":..., "permission_suggestions":[...], "blocked_path":...}}
host   → {"type":"control_response","response":{"subtype":"success","request_id":"r1",
          "response":{"behavior":"allow","updatedInput":{"command":"ls"},"toolUseID":"toolu_1"}}}
host   → ... "response":{"behavior":"deny","message":"The user did not allow this tool call.","toolUseID":"toolu_1"}
claude → {"type":"control_cancel_request","request_id":"r1"}
```

The host sends requests the same way (`initialize`, `set_permission_mode`, `interrupt`), and Claude Code answers with a `control_response`. A request the host does not serve (`hook_callback`, `mcp_message`, `elicitation`) gets `{"subtype":"error","request_id":...,"error":...}`. `ControlLawsTest` checks that a question and an answer read back.

What the runner does with a question:

1. `ExitPlanMode` is refused: its plan is already the reply, and the user changes modes in Lotuspad. `AskUserQuestion` is refused: the model asks in its reply.
2. The user's rules (`lotus.agent.Permissions`: command patterns, `edit:<glob>`, `fetch:<glob>`, `tool:<glob>`) are asked with the call as Lotuspad names it. A rule that allows it answers yes at once.
3. Otherwise the call's card turns into an approval card (`AgentEvent.Approval`) and `run` returns. Allow, Always allow and Deny reach `ClaudeCode.answer`, which writes the answer and reads on. A no comes back as a DENIED tool.

## Modes

| Lotuspad | Claude Code | What runs unasked |
|---|---|---|
| Plan | `plan` | reading; the plan is shown and leaving plan mode is refused |
| Ask | `default` | reading; edits, commands and fetches ask |
| Edits | `acceptEdits` | reading and file edits in the folder; commands and fetches ask |
| Auto | `auto` | what Claude Code's classifier judges safe; the rest asks |

Claude Code's own allow and deny rules in `~/.claude/settings.json` and the project's `.claude/settings.json` apply before any question reaches Lotuspad.

## Changes, Review, checkpoints

A turn starts with a look at the folder (`FolderSnapshot`, with each tracked file's text before from `git stash create`). After each `Edit`, `Write`, `MultiEdit` or `Bash` result the folder is compared again, and each changed file becomes a `FileChanged` once per new text. A file git does not track has no before in that look; the `Edit` or `Write` result's `originalFile` gives it. So Review, the change list, Revert and checkpoints work as for the other backends.

## Settings

The Model page has a Claude Code provider. Its Account row shows what `claude auth status` and `claude auth status --text` say: "Signed in as ann@example.com (Ann's Org) with a Claude account", "Not signed in" with Sign in, which runs `claude auth login` in a Lotuspad terminal tab, or "Not installed" with Install in a terminal (`curl -fsSL https://claude.ai/install.sh | bash`; on Windows `powershell -ExecutionPolicy ByPass -c "irm https://claude.ai/install.ps1 | iex"`). Check again asks once more. The model is empty for Claude Code's default, an alias (`opus`, `sonnet`, `haiku`, `fable`) or a full name. Load models sends `initialize` to a short-lived `claude -p --no-session-persistence` and lists its `models` (no model is called). Effort is Low, Medium, High or Extra high (`--effort low|medium|high|xhigh`). The composer shows "Claude Code" for the default model and the context and output tokens from the stream.

## What does not apply inside Claude Code

Claude Code runs with its own tools, so these Lotuspad features do not reach it:

- Lotuspad's tools (`ProjectTools`, `web_fetch` and its redirect rules, background commands, `task` subagents from `~/.lotuspad/agents`).
- The language servers' problems after an edit and the `diagnostics` tool. They could reach it later through `--mcp-config` with a small MCP server.
- `~/.lotuspad/hooks.json`, `~/.lotuspad/mcp.json` and Lotuspad's skills and slash commands. Typing a slash command sends it to Claude Code as text.
- Pictures mentioned as `@mock.png` are not attached as images. Claude Code can read them with its `Read` tool.
- Replies arrive one message at a time, not token by token (`--include-partial-messages` is not used).

What applies is the user's Claude Code setup: `~/.claude/settings.json`, `CLAUDE.md` files, hooks (their `hook_started` and `hook_response` lines are read and dropped), plugins, skills, agents and MCP servers.

## Tests

- `ClaudeEventsLawsTest`: lines written by hand from the shapes above, any text never throws, garbled and reshaped lines never throw, an unknown type means nothing, a tool_use and its tool_result are one finished call, an error result is an error notice and not a reply.
- `ControlLawsTest`: a question and an answer read back, an allow carries the input asked about, the mode table.
- `ClaudeCodeTest`: a stand-in `claude` in Python (`lotus-agent/src/test/resources/fake_claude.py`) speaks the protocol. It covers one process per session, a question answered yes and no, the user's rules answering first, an untracked file's before, the plan, an error result, a dead process and the resume, Stop and a new model, `forget`, the models and the account.
- `AgentSettingsLawsTest`: settings render and read back, Claude Code included.
- `ClaudeCodeSessionTest` (lotus-pad): headless Lotuspad on the stand-in. A request shows its card, the approval is answered, the file is in Review, a no leaves the folder alone, an error is shown as an error, and Settings shows who is signed in.
- `ClaudeCodeRealTest`: opt-in with `-Dlotus.realClaude=true`. It sends one haiku request in a temp folder and keeps the lines in `lotus-agent/target/claude-real.jsonl`. Run on 2026-12-03 with Claude Code 2.1.307, it ended "Claude Code: Credit balance is too low" with no reply, as above.
