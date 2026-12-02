# Spike: Codex that asks before it acts (task 3.16)

> Vietnamese reader copy: [codex-approvals.vi.md](codex-approvals.vi.md). Keep both in sync in the same commit.

## Question

Lotuspad runs Codex as `codex exec --json` (see `agent-harness.md`). That mode never stops to ask: Ask and Plan
run read-only, Edits and Auto may write. Can Codex pause on a command or an edit, show the approval card, and go
on with the user's answer, as the AgentScope backend does?

## Finding

Not with `codex exec`: it has no way to answer a question mid-run. Yes with **`codex app-server`**, the JSON-RPC
protocol the Codex IDE extensions use (Codex CLI 0.173.0, marked experimental). Checked here:

- `codex app-server` reads and writes one JSON-RPC message per line on standard input and output.
- `initialize` (`clientInfo`), then the `initialized` notification, then `thread/start` with `cwd`,
  `approvalPolicy` (`on-request`) and `sandbox` (`workspace-write`) answered at once, without a signed-in
  account: a thread id, its model and its rollout file.
- `codex app-server generate-json-schema` writes the whole protocol as JSON Schema. The parts Lotuspad needs:

| Direction | Method | Use |
|---|---|---|
| client → server | `turn/start` (`threadId`, `input`, `model`, `effort`, `approvalPolicy`, `sandboxPolicy`) | send a request |
| client → server | `turn/interrupt` | Stop |
| client → server | `thread/resume` | continue a thread after a restart (task 3.2, natively) |
| client → server | `thread/compact/start`, `thread/revert` | compaction and rewind on Codex's side |
| client → server | `model/list` | the Codex model picker |
| server → client | `item/started`, `item/completed`, `item/agentMessage/delta`, `item/reasoning/textDelta`, `item/commandExecution/outputDelta`, `turn/plan/updated`, `thread/tokenUsage/updated`, `turn/completed` | the transcript, streamed |
| server → client (request) | `item/commandExecution/requestApproval` (`command`, `cwd`, `reason`, `itemId`) | ask before a command |
| server → client (request) | `item/fileChange/requestApproval` (`itemId`, `reason`, `grantRoot`) | ask before an edit |

An approval is answered with a decision: `accept`, `acceptForSession`, `decline` or `cancel` (commands also take
`acceptWithExecpolicyAmendment`, which matches "Always allow").

Not checked: a whole turn and a real approval, which need a signed-in account; this container has none.

## Decision

Build a second Codex runner on `codex app-server` (new task 3.16b) and keep `codex exec` as the fallback for
older Codex versions:

- One app-server process per folder, owned by an engine like `Codex` (OOP shell); a pure reader turns its
  notifications into `AgentEvent`s, as `CodexEvents` does for `codex exec`.
- A server request for approval becomes `AgentEvent.Approval`; `AgentPort.answer` sends the JSON-RPC response
  with `accept` or `decline` (`acceptForSession` for "Always allow").
- The modes map to `approvalPolicy`: Ask asks for commands and edits, Edits for commands only, Plan runs
  read-only, Auto never asks.
- `thread/resume` replaces the transcript replay for Codex, and `model/list` fills the model picker.

Risks: the protocol is marked experimental and has changed between releases (methods were renamed in 0.17x), so
the reader must ignore what it does not know and the runner must check `initialize`'s answer.

## Outcome (task 3.16b)

Built as decided, with these differences:

- One app-server process for Lotuspad, not one per folder: each thread and each turn carries its own `cwd`.
  `lotus.agent.codex.CodexServer` owns it; a reader thread routes answers to their callers and notifications and
  requests to their thread's inbox, and the pure `AppServerEvents` reads them. A process that ends is started
  again by the next request, with new threads.
- Modes: Ask is `readOnly` with `untrusted`, Edits `workspaceWrite` with `untrusted`, Plan `readOnly` with
  `never`, Auto `workspaceWrite` with network and `never`.
- Before an approval reaches the user, Lotuspad checks its own rules (`Permissions`, task 3.15) and answers
  `accept` itself when they allow the call. "Always allow" adds a Lotuspad rule rather than sending
  `acceptForSession`, so one list of rules serves both backends. A stopped turn cancels what it asked.
- A file's text before a patch is read when Codex announces the patch (`item/started`), so the diff and the
  checkpoint are exact; commands are compared by folder snapshots, as for `codex exec`.
- `thread/resume` is not used: threads live as long as the process, and after a restart the replay (task 3.2)
  restores the conversation, as for the other backend.
- Lotuspad falls back to `codex exec` when the app server does not start. The command line (`lotus-agent`) still
  runs `codex exec`.

Tested against a stand-in server written from the schema (`fake_codex_app_server.py`), not a signed-in Codex.
