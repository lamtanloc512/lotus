# 102. Claude Code's lifecycle hooks for Lotuspad's own agent

> Vietnamese reader copy: [0102-lifecycle-hooks.vi.md](0102-lifecycle-hooks.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad's own agent (`lotus.agent.scope`) ran one kind of hook: a command after an edit of a file that matches a glob (`afterEdit` in `~/.lotuspad/hooks.json`). Claude Code users already have hooks in their settings files that guard commands, format edits, add context to a request and keep the agent working until the tests pass. Those hooks did nothing when the same user ran Lotuspad's agent.

## Decision

**Claude Code's model, its names and its schema.** `lotus.agent.Lifecycle` is pure. It reads the `hooks` member of a settings file as Claude Code does: per event, groups with a `matcher` and a list of `{"type": "command", "command", "timeout"}`. The events are `PreToolUse`, `PostToolUse`, `UserPromptSubmit`, `SessionStart` and `Stop`. Another event, or a `prompt` or `http` hook, is named as a problem and not run.

- **Matcher.** `""`, `*` or none matches every name. A matcher of only letters, digits, `_`, `-`, spaces, `,` and `|` is a list of exact names. Any other is a regular expression found anywhere in the name. `SessionStart` matches its source (`startup`, `resume`). `UserPromptSubmit` and `Stop` ignore the matcher.
- **Tool names and inputs as Claude Code's.** `Lifecycle.toolName` and `toolInput`, so a matcher and a script written for Claude Code match and read the same fields:

| Lotuspad | Claude Code | Input |
|---|---|---|
| `execute` | `Bash` | `timeout` in milliseconds |
| `start_background` | `Bash` | `run_in_background: true` |
| `execute_outside_sandbox` (ADR 0103) | `Bash` | `dangerouslyDisableSandbox: true` |
| `read_file`, `write_file`, `edit_file`, `multi_edit` | `Read`, `Write`, `Edit`, `MultiEdit` | `path` is `file_path`, absolute |
| `list_files`, `glob_files`, `grep_files` | `LS`, `Glob`, `Grep` | `LS`'s `path` absolute |
| `web_fetch`, `web_search`, `todo_write`, `task`, `skill` | `WebFetch`, `WebSearch`, `TodoWrite`, `Task`, `Skill` | as is |
| a tool of MCP server `s` | `mcp__s__tool` | as is |

  `lotusInput` undoes `toolInput`, for an `updatedInput` a hook gives.
- **Input.** Each command reads JSON on standard input: `session_id`, `transcript_path` (the file Lotuspad keeps the session in, `~/.lotuspad/sessions/<launch>-<id>.session`, through `Agents.transcripts` and `SessionStore.where`; Lotuspad's own format, not Claude Code's JSONL; `""` where sessions are not kept), `cwd`, `permission_mode` (`default`, `acceptEdits`, `plan`, `bypassPermissions`), `hook_event_name`, and the event's own fields: `tool_name`, `tool_input`, `tool_use_id`, `tool_response` (the result's text); `prompt`; `source` and `model`; `stop_hook_active` and `last_assistant_message`.
- **Output, as Claude Code reads it** (`Lifecycle.reply`):
  - Exit 2 blocks. `PreToolUse`: the call is refused and the standard error goes to the model as its result. `UserPromptSubmit`: the request is not sent. `Stop`: the agent goes on. `PostToolUse`: the standard error goes to the model as feedback (the tool already ran). `SessionStart`: shown to the user only.
  - A JSON object on standard output decides with any other exit: `continue`, `stopReason`, `systemMessage`, `decision: "block"` with `reason`, and `hookSpecificOutput` with `permissionDecision` (`allow`, `deny`, `ask`; `defer` is no decision), `permissionDecisionReason`, `updatedInput` and `additionalContext`.
  - Plain text with exit 0 is context for the model on `UserPromptSubmit` and `SessionStart`.
  - Another exit, a timeout, or JSON that does not read is an error line in the session and decides nothing.
- **Many hooks, one answer.** `Lifecycle.Reply` is a monoid: the strongest decision (`deny` over `ask` over `allow`), reasons, context and lines in order, any halt, the first replacement input. All the matching commands of an event run at once and their replies combine.
- **Timeout.** Per command, in seconds. Without one: 600 s, and 30 s for `UserPromptSubmit`, as Claude Code. A command past it is killed with what it started.
- **Stop.** Each run of hooks belongs to a session. Stop kills that session's hook commands with what they started (`LifecycleHooks.stop`), and a caller interrupted while it waits kills its own. The calls the hook was deciding are refused as stopped, the run ends as a stop within the grace, and the model keeps the conversation (no "cut off").

**Where it runs.** `scope.LifecycleHooks` is the engine. Each command runs under the login shell (the same as `execute`), in the project folder, with `CLAUDE_PROJECT_DIR` set. Each runs on a virtual thread, with its output kept to 64 KB a stream. The caller waits on the agent's thread, never the UI thread.

- **`PreToolUse` and `PostToolUse`: the `Gate` middleware** (`onActing`). It wraps each step's tool calls before AgentScope's permission check, for the agent and its subagents:
  - a call a hook denies gets the reason as its result and does not run;
  - one it allows runs without asking, in every mode, except `execute_outside_sandbox`: an allow does not answer for it (`Agents.decision`, ADR 0103), its card shows in every mode;
  - one it asks about is asked of the user at once, with the subagent approval path (`askUser`). This holds in Auto too, so `ask` is never weaker than the mode;
  - an `updatedInput` replaces the call's input before anything is decided: the session is shown the call again with it (`AgentEvent.ToolCall` with the same id), so the card the user answers shows what runs.

  A call the user already allowed is not gated again. After the step, each call that ran is told to `PostToolUse` with its result. With no hook of the two events the middleware adds nothing.
- **`continue: false` ends the turn**, from any event, as Claude Code's docs say. From `PreToolUse` it comes before the decision: the call and the step's other calls do not run, each gets `A hook stopped the turn: <stopReason>` as its result. From `PostToolUse` the call has run. The user sees that note, and the run ends as a stop (`Agents.stop`, `Finished` with `stopped`), so the model is not called again. `UserPromptSubmit` sends nothing; `Stop` lets the agent stop.
- **Context for the model** (`additionalContext`, feedback, plain text) goes into a `<system-reminder>` message before the model's next step, through the steering middleware that already adds the user's steers.
- **`UserPromptSubmit` and `SessionStart`** run before a request is sent; what they add goes with it. `SessionStart` runs at a session's first request in an agent, with `startup`, or `resume` when the model remembers the session. A blocked request is a note and the run ends with nothing sent.
- **`Stop`** runs when the agent would end its turn (after the plan reminder). A block sends `Stop hook feedback:` and the reason as the next message, at most 10 times a request. `stop_hook_active` is true after the first.
- **In the session** hook output is a note, as Claude Code words it: `PreToolUse:Bash hook error: [command]: reason`, `PostToolUse:Edit hook feedback: …`, `Stop hook feedback: …`, `UserPromptSubmit operation blocked by hook`, a `systemMessage` as it is.

Left out: `updatedToolOutput` is not read: `PostToolUse` runs after AgentScope has put the result in the model's memory, and replacing it there is a change of its own. `tool_response` is the result's text, not Claude Code's object per tool (`stdout`, `stderr`, `filePath`…), which would need each tool's result typed.

**Where hooks come from: the shared setup (ADR 0082).** A hook is an item, `Item.Kind.HOOK`, named `Event(matcher) command`, with `Effective.Payload.Hook`.

- **Lotuspad's own** are in the `hooks` member of `~/.lotuspad/hooks.json`, beside `afterEdit`.
- **Imported from Claude Code.** `Importer` reads `~/.claude/settings.json` and copies each command hook into `hooks.json` (`Lifecycle.put`, which keeps every other member and hook as written). The ledger then never imports it twice.
- **A hook imported from Claude Code is on for Lotuspad's harness too** (`Ledger.defaults`). Other items come in off for it. A hook that guards Claude Code's commands should guard Lotuspad's agent the day it is imported, not after the user finds a switch.
- **A trusted project's own**: `.claude/settings.json`, `.claude/settings.local.json` and `.lotuspad/hooks.json`, read live as `Origin.PROJECT`. Each is in the trust record (`ClaudeTrust` over `ProjectSettings.TRUSTED`, which also holds `.lotuspad/mcp.json`): hashed, and asked about before a run of Lotuspad's agent or Claude Code as long as it names a command not trusted as it is. A cloned project's `.lotuspad/hooks.json` runs nothing until the user trusts it, and one changed since is asked about again. The sandbox cannot write any of them (ADR 0103).
- **The switch per provider.**
  - Lotuspad's agent runs the hooks on for it (`ScopeAgents.lifecycle`).
  - Claude Code is handed its own `settings.json` without the hooks switched off for it, and with the hooks switched on for it that did not come from Claude Code (`SetupStore.claudeHooks`, `Lifecycle.edit`, which leaves other hook types as written). A hook imported from Claude Code is never handed back to it: one the user deletes from `~/.claude/settings.json` is gone from Claude Code's runs, while Lotuspad's own copy stays until the user removes it in Settings. The import stays idempotent: the ledger does not copy the deleted hook again.
  - Codex reads its own hooks; its column shows no switch.
- **`afterEdit` stays.** It is a `PostToolUse` on the edit tools with a path glob and a `{file}` argument. It runs as before, inside the edit, so its formatter's change is part of the edit's result.

**Laws** (`LifecycleLawsTest`, jqwik):

- `parse(render(cs))` is `cs` grouped by event;
- putting a hook twice is putting it once;
- an edit drops only what it picks and keeps every other hook;
- `Reply.combine` is associative with `EMPTY` its identity;
- a deny anywhere is the combined decision;
- `lotusInput` undoes `toolInput`;
- a list matcher matches exactly its names.

`LifecycleHooksTest` runs real scripts against the real agent:

- exit 2 refuses an edit in Auto and the model hears why;
- an `ask` pauses Auto, and yes runs the edit;
- an `allow` skips Ask mode's question;
- `PostToolUse` reads `Edit` and an absolute `file_path`;
- a prompt hook blocks before the model is called;
- start context arrives, and a `Stop` block sends the agent on once;
- a hook past its timeout is killed;
- an `allow` hook on `Bash` still leaves `execute_outside_sandbox` to the user's card, in Ask and in Auto;
- with one hook asking and another changing the input, the session shows the changed command and the yes runs it, not the model's;
- Stop during a slow `PreToolUse` hook kills it and its children within the grace, the edit does not run, and the conversation is kept.

`ImportLawsTest` and `SetupStoreTest` cover the import and the switches, and that a hook deleted in Claude Code is not handed back while a second import copies nothing. `ClaudeTrustLawsTest` and `ProjectSettingsTest` cover `.lotuspad/hooks.json` and `.lotuspad/mcp.json` under the trust record.
