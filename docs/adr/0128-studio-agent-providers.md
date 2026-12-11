# 128. Lotus Studio's agent providers, keys and the Agent settings

> Vietnamese reader copy: [0128-studio-agent-providers.vi.md](0128-studio-agent-providers.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Proposed (step 17 of ADR 0110's roadmap)
- **Context:** Lotus Studio's AI section offered five providers, but only Anthropic and
  OpenAI-compatible services ran: Claude Code, Codex and OpenCode were listed and did nothing. A key
  could only be given by editing `agent.properties` by hand or through the environment, the page
  never said whether a provider could run, and the Agent section was empty, so the engine always
  ran with its built-in options. Lotuspad does all of this inside one class (`ScopeAgents`); Studio
  needs the same in its layers (ADR 0110).

## Decision

**One port routes every provider.** `infrastructure.agent.Backends` is the `AgentPort` the
container makes. At each run it reads the provider off the settings: Anthropic and OpenAI go to
AgentScope (`SettingsAgent`, one `Agents` per folder, model, key and options); Claude Code, Codex
(its app server first, so it stops to ask, and `codex exec` when that cannot start) and OpenCode go
to `lotus-agent`'s runners, each found on the search path when first used and looked for again
while it is missing, so a program installed while the window is open is found. A session's later
calls (answers, steers, stops) go to the provider its turn ran on, whatever the settings say by
then, as an approval must be answered by the agent that asked. A program that does not know the
session is told the conversation so far (`Replay`).

**Keys are kept by the port, never by the state.** `KeyFile` keeps one `<provider>.api_key` line
per service in `~/.lotus-studio/agent.properties`, written whole and readable by the user only; a
key in the environment (`ANTHROPIC_API_KEY`, `OPENAI_API_KEY`) wins over it. The page holds a key
only while it is typed: Save sends it in `SaveApiKey` and clears the field, and what comes back is an
`Access`, whose key is masked (its first and last four characters). Every value that carries a key
(`AiMessage.TypeKey`, `SaveApiKey`, `SettingsPage.AiPage`, the engine's cache key) masks it in
`toString`. A key changed while the window is open reaches the next request, because the engine's
cache is keyed by it. An OpenAI-compatible service on this machine (`localhost`, `127.0.0.1`,
`[::1]`) runs with no key.

**The AI section says how the chosen provider stands.** When the section comes into view, or
another provider is chosen while it shows, `AiFollowsPage` sends `AiMessage.Check`; the answer
(`Access`: installed, the account in the provider's words, the masked key) is drawn under the
section's settings. A service shows its key, a field, Save and Forget; a command line shows whether
it is installed, with Install running its install line in a terminal tab, and its account, with Sign
in running `claude auth login`, `codex login` or `opencode auth login` there. Each answer asks
readiness again, so the composer follows a key saved or a program installed.

**The Agent section sets how the agent works.** `AgentSectionSettings` lists Lotuspad's agent
settings (the mode a new session starts in, steps, instructions, plan reminders, commands allowed
without asking, when to sum the conversation up, the sandbox, its network and writable folders), and
the pure `Working.of(settings)` reads them into the mode and `AgentOptions`; generative UI stays off,
as the window does not draw it. A new session starts in the chosen mode.

**What the agent may do is the user's alone.** The AI and Agent settings are not `perProject`: a
project's `.lotuspad/settings.json` cannot name the provider, the service's address, the commands
run without asking or the sandbox, since opening a folder must not send its code or a key elsewhere
or widen what the agent may run.

## Consequences

- Laws: `WorkingLawsTest` (the defaults are the engine's but generative UI; a mode read back; steps
  at least one; a list's entries never blank), `AccessLawsTest` (a masked key never longer than the
  key, never the key once it is longer than eight characters; only command lines sign in and
  install), `KeyFileTest`, `AiHandlerTest`, `SettingsAgentTest`.
- The project's trust of Claude Code's and Codex's own files, the setup store handed to each run and
  the providers' model lists are not here yet; Lotuspad's `ScopeAgents` has them and they come next.
