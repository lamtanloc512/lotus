# 104. Claude Code: live switches and MCP sign-in

> Vietnamese reader copy: [0104-claude-code-live-switches-and-mcp-sign-in.vi.md](0104-claude-code-live-switches-and-mcp-sign-in.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad runs each Claude Code session as one `claude -p --input-format stream-json --output-format stream-json --permission-prompts host` process (`lotus.agent.claude.ClaudeCode`). Two things worked worse there than in a terminal. A new model or effort ended the process and started another with `--resume`, which dropped its MCP connections and background tasks and cost a start. And an MCP server that wants a browser sign-in stayed `needs-auth` for good: the process has no `/mcp` dialog.

## What the CLI offers (Claude Code 2.1.329, tried on the real program)

- The control protocol takes, from the host: `set_model` (`{"model"}`, answered with the model it resolved; `default` is its own; an unknown one is an error `Model '…' not found`, and the model stays), `apply_flag_settings` (`{"settings":{"effortLevel": "high" | null}}`; null is the model's own effort), `set_permission_mode` (`{"mode"}`), `set_max_thinking_tokens`, `mcp_status` (`{"mcpServers":[{"name","status","error",…}]}`), `mcp_authenticate` (`{"serverName"}`) and `mcp_reconnect` (`{"serverName"}`).
- A switch written just before a user message applies to that message's turn: the lines are taken in order.
- `system/init` lists `mcp_servers` with `status` one of `connected`, `pending`, `needs-auth`, `failed`, `disabled`.
- `mcp_authenticate` answers `{"authUrl", "requiresUserAction": true, "callbackExpected": true, "redirectScheme": "localhost", "callbackPort", "state"}` and does not open the browser. The process listens on `localhost` for the browser to come back, stores the tokens itself, and connects the server again. A claude.ai connector answers with a page and `callbackExpected: false`. A server it does not know is an error `Server not found: …`.
- `claude mcp login <name>` signs in from a terminal.

## Decision

1. **Switches go to the running process.** `ClaudeCode.proc` starts a process again only for another folder, another trust of the project or other setup flags. Another model is `set_model`, another effort `apply_flag_settings` with `effortLevel`, another mode `set_permission_mode` (as before). Each is written before the request it applies to. A switch Claude Code refuses is said in the turn as a note ("Claude Code could not switch to …"), and the process's model or effort is marked unsure, so the next request asks again. A blank model is `default`; a blank effort is `null`, the model's own effort.
2. **The requests are values.** `Control.Request` is a sealed type (`Mode`, `Model`, `Effort`, `Status`, `Authenticate`, `Reconnect`) with `render` and `readRequest`. `Control.servers` reads a status answer and `Control.signIn` an authenticate answer, both into `lotus.agent.McpStatus` (server, state, error). `ClaudeEvents.Listed.servers()` gives the init line's statuses.
3. **A sign-in runs in a helper process.** A session's process reads its lines only while a turn runs, so a sign-in does not use it. `ClaudeCode.signIn(root, server, open, patience)` starts a short-lived Claude Code in the folder with the session's flags. It is sent no conversation, so it calls no model. The helper is asked `mcp_authenticate`, and the page is handed to `open`, which the pad opens in the browser. The helper is then asked `mcp_status` every two seconds until the server leaves `needs-auth` or five minutes pass. For a claude.ai connector it is also sent `mcp_reconnect` each time. When the server is connected, every live session process is sent `mcp_reconnect` for it, so sessions use it from their next step without starting again. `ClaudeCode.checkMcp(root)` asks such a helper `mcp_status`, waiting up to 15 s for `pending` servers. `ClaudeCode.mcpServers(root)` gives what the last init line, check or sign-in in the folder said.
4. **Lotuspad never sees the tokens.** It handles the page's address and the server's state. The browser returns to Claude Code's own listener, and Claude Code keeps the sign-in in its own store.
5. **The pad.** `AgentPort` gains `claudeMcp`, `checkClaudeMcp` and `signInClaudeMcp`; `ScopeAgents` serves them with the installed Claude Code. `McpSignIns` is a value kept in `Chat`: what each folder's servers are, the servers a sign-in runs for, the folders a check runs in, and the folders whose card was closed. All of it changes through messages (`Look`, `Check`, `Seen`, `SignIn`, `Opened`, `SignedIn`, `Dismiss`, `InTerminal`), and the work runs as `Cmd`s. A turn's end and each reading of the setup (`Customize.read`) look again.
   - **The session.** Under a Claude Code session's conversation a card says how many servers wait for a sign-in, with Sign in buttons for the first three and a close button. A closed card comes back when the servers that wait change.
   - **Settings › Skills & MCP.** The page has a line with a Sign in button for each server that waits, and Check sign-ins (or Check again). A row of a server that waits has its own Sign in button; a plugin's server is matched under Claude Code's name, `plugin:<plugin>:<server>`.
   - **Feedback.** Opening the page shows a notice. The end says Signed in, Still waits or Did not connect. A failed sign-in, or one never finished, offers Sign in in a terminal, which runs `claude mcp login '<server>'` in a terminal tab in the folder.

## Measured

The same four short turns ran twice on the real CLI (`sonnet` at medium effort, no MCP servers, a fresh system prompt suffix for each run): once with a restart and `--resume` for each switch, as before, and once with the switches sent live. The numbers are the `usage` of each turn's `result`:

| Turn | Cache read, restart | Cache read, live | Seconds, restart | Seconds, live |
|---|---|---|---|---|
| first after switching to haiku | 11,853 | 11,853 | 4.4 | 3.6 |
| first after switching back to sonnet | 32,361 | 32,363 | 4.0 | 3.2 |
| first after effort medium → high | 36,491 | 36,790 | 4.4 | 3.7 |

The prompt cache lives at the API and is keyed on the request's text. A resumed conversation sends the same text, so a restart lost no cache: the reads are the same within noise. A live switch saves the process start, about 0.7 s per switch here and more with MCP servers to connect. It also keeps the process's MCP connections, signed-in servers and background tasks, which a restart ended.

## Laws

`ControlLawsTest`: a request read back from its rendering is itself; a permission mode names its mode again; servers read back from a status answer and from an init line (without errors, which init does not carry); a blank model renders as `default` and a blank effort as null. `McpSignInsTest`: what waits is what was seen last, in order; a sign-in's outcome laid on twice is laid on once and frees its server; a closed card stays closed while the same servers wait and comes back when they change. `ClaudeCodeTest` drives the stand-in `claude`: switches go to the one process before the request, a refused model is said and asked again, a sign-in opens the page, connects and reconnects the session's process, a refused sign-in fails with Claude Code's reason, and a check lists the servers. `SetupViewTest` drives the page's buttons headless.

## Not verified

A full browser sign-in to a real OAuth server was not run, since it needs someone's account. `mcp_authenticate` was run against a real server (Figma) and returned its page and callback port. What follows the browser's return, the helper's reconnect and `mcp_reconnect` reading the stored tokens in a session's process, comes from the CLI's code and docs, not from a run.
