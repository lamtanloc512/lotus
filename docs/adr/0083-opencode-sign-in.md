# 83. Signing in to OpenCode without holding its token

> Vietnamese reader copy: [0083-opencode-sign-in.vi.md](0083-opencode-sign-in.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted
- **Context:** OpenCode Zen and OpenCode Go are OpenAI-compatible services in Settings that need a pasted key (`OPENCODE_API_KEY`, `Services`, `Catalog`). Users asked to sign in by browser instead. A spike ran OpenCode 2.3.2's own server against this machine's install.

## What the spike found

- `opencode serve --hostname 127.0.0.1 --port N` prints `server password <random>` on its standard output and asks HTTP Basic for every call, user `opencode`; a call without it is `401`.
- `GET /api/integration` lists 340 integrations, each with `methods[]` (`key`, `env`, `oauth`, `command`, `external`) and `connections[]` (the credentials OpenCode holds, by id and label, never their secrets).
- Browser or device sign-in exists for `opencode` (named "OpenCode Console": the Zen account, method `device`), `openai` (ChatGPT), `github-copilot`, `gitlab`, `xai` and others. **`opencode-go` has only `key` and `env`**: OpenCode Go cannot be signed in to by browser in this version.
- `POST /api/integration/opencode/connect/oauth {"methodID": "device"}` answers `{attemptID, url: "https://opencode.ai/console/device?user_code=…", instructions: "Enter code: …", mode: "auto", time: {created, expires}}` (ten minutes). `mode: "auto"` means OpenCode's server finishes the device flow itself: the client only opens the address and polls. `GET …/{attemptID}` said `pending`; `DELETE …/{attemptID}` cancelled it (`204`, then not found). No sign-in was completed.
- Credentials stay in OpenCode's store. The server offers no OpenAI-compatible endpoint that uses them: `/api/experimental/generate/text` takes one prompt and a model and gives text, with no messages or tools, so Lotuspad's own harness cannot run on it. The agent runs on them only through OpenCode's sessions (`/api/session`, `/api/event`, `/api/permission/request`).

## Decision

1. Lotuspad never reads OpenCode's credential store (`~/.local/share/opencode/opencode.db`, `auth.json`) and never asks the server for a token. Using the account from Lotuspad's own harness would need exactly that, so it is not built.
2. Sign-in goes through `opencode serve` on loopback, started with the password it prints, as `codex app-server` is: Start, open the `url` in the browser, show the `instructions`, poll every two seconds until `complete`, `failed` or `expired`, `DELETE` on cancel.
3. The account is then used by running the agent **on OpenCode**: a fourth backend (provider `OPENCODE`) that drives `opencode serve`'s sessions as `CodexServer` drives Codex's threads, with its events as `AgentEvent`s and its permission requests as approval cards. It reads its own setup for now: handing it ADR 0082's set (a config of its own, as Codex gets a `CODEX_HOME`) is later work, and the Customize section says so.
4. Settings keeps the pasted key for OpenCode Zen and Go, which run on Lotuspad's own agent; the account is signed in from the OpenCode provider, which runs on OpenCode. OpenCode Go has no browser sign-in, so it keeps the key in any case.

## Built

- `lotus.agent.opencode`: `OpenCodeEvents` (pure: a stream line read as Lotuspad's events for one session, a run's end, a permission request; the pending requests; the model list), `SignIn` (pure: an attempt, its status, the accounts' labels), and `OpenCode`, the engine: `opencode serve --hostname 127.0.0.1 --port 0`, its address and password read from its first lines and kept in memory, HTTP Basic on every call, stopped on close.
- A run creates (or reuses) an OpenCode session in the folder with the mode as permission rules (Auto allows all; Accept Edits reads and edits; Ask reads; Plan reads and denies the rest; a later rule wins), sends the request, and reads `GET /api/event` until the run ends or asks; `answer` replies and reads on. OpenCode refuses every waiting request of a session when one is refused, so `answer` first asks about any request not shown yet, then sends allowances before refusals, each refusal with a reason so the run goes on. An edit's file is read before and after, and its change is reported.
- Provider `OPENCODE` (`AgentSettings`): Settings › AI has an OpenCode row (account, Sign in to OpenCode, the model as `provider/model` from `GET /api/model`); Sign in opens the attempt's page and waits up to ten minutes, asking every two seconds, then runs the agent on OpenCode. The command line's `Engine` runs on it too.
- Laws (`OpenCodeEventsLawsTest`): a line of another session, or not an event, means nothing; a block's deltas put together are its text; a call carries the tool name said when its input started and its result names the same call; each end is read once; a model reads back as its two halves; each mode allows what it says under last-match-wins; every model listed that is on and not deprecated is offered once. `SettingsTest.openCodeSignsInThroughItsOwnServer` drives the sign-in headless.
- Checked against OpenCode 2.3.2 on this machine: a write in Auto, an edit allowed and a command refused in Ask (the run went on), the account's labels, 592 models.

## Options weighed

| Option | Token in Lotuspad | Work | Verdict |
|---|---|---|---|
| Read the token from OpenCode's database and call Zen's API | yes | small | refused: holds the user's credential, against OpenCode's design and terms |
| `generate/text` as the model | no | small | cannot carry messages or tools |
| OpenCode as a backend over `opencode serve` | no | large (a backend like `CodexServer`) | chosen |
| Keep the pasted key | the user's own key | none | kept meanwhile, and for Go |

## Consequences

- OpenCode runs with its own tools, MCP servers and skills; Lotuspad's language-server checks and ADR 0082's switches do not apply to it yet.
- The server's password stays in memory only, the server binds to `127.0.0.1`, and it stops when Lotuspad quits.
