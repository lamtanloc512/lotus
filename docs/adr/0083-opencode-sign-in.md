# 83. Signing in to OpenCode without holding its token

> Vietnamese reader copy: [0083-opencode-sign-in.vi.md](0083-opencode-sign-in.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Proposed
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
3. The account is then used by running the agent **on OpenCode**: a fourth backend (provider `OPENCODE`) that drives `opencode serve`'s sessions as `CodexServer` drives Codex's threads, with its events as `AgentEvent`s and its permission requests as approval cards. Its setup comes from ADR 0082 like the others.
4. Until that backend exists, Settings keeps the pasted key for OpenCode Zen and Go; the Sign in button is not shown, because a signed-in account Lotuspad could not use would mislead. OpenCode Go keeps the key in any case: it has no browser sign-in.

## Options weighed

| Option | Token in Lotuspad | Work | Verdict |
|---|---|---|---|
| Read the token from OpenCode's database and call Zen's API | yes | small | refused: holds the user's credential, against OpenCode's design and terms |
| `generate/text` as the model | no | small | cannot carry messages or tools |
| OpenCode as a backend over `opencode serve` | no | large (a backend like `CodexServer`) | chosen |
| Keep the pasted key | the user's own key | none | kept meanwhile, and for Go |

## Consequences

- Nothing in Lotuspad changes until the OpenCode backend is built; this records the spike so it starts from facts.
- The backend must keep the server's password in memory only, bind to `127.0.0.1`, and stop the server when Lotuspad quits.
