# 8. Agent harness

> Vietnamese reader copy: [0008-agent-harness.vi.md](0008-agent-harness.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted; its `ReActAgent` is superseded by [0050](0050-harness-agent.md)
- **Context:** See [`agent-harness.md`](../research/agent-harness.md)

## Decision

the coding agent is AgentScope Java's `ReActAgent` with our own `ProjectTools` and `WebTools` (`web_fetch`, asked about in every mode but Auto, never covered by the allowed commands), in `lotus-agent` (class path only: AgentScope's dependencies are not JPMS modules, so Lotuspad runs on the class path too). The session model (`lotus.agent`) is pure and never sees AgentScope types; views reach the agent through `Cmd.stream` and an `AgentPort`. Dialogs are `ui.stack` layers. Settings are a value (`Prefs`, round-trip law) saved through the `Env`; the agent's are `AgentOptions` (steps, allowed command patterns checked by the pure `lotus.agent.Commands`, and whether to read the instruction files: the user's `~/.lotuspad/AGENTS.md`, then the project's AGENTS.md or CLAUDE.md).
