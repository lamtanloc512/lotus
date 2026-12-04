# 40. Agent cost

> Vietnamese reader copy: [0040-agent-cost.vi.md](0040-agent-cost.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted
- **Context:** See [`agentscope-harness.md`](../research/agentscope-harness.md)

## Decision

the AgentScope backend is measured by what its requests cost: `TokenBench` (opt-in, `-Dlotus.tokenBench=true`) runs a scripted session against a stand-in for Anthropic's API and writes each request's size, cache reads and writes and the input billed to `target/token-bench.md`. every model's requests are cached as its provider asks (`Caching`: marks for Anthropic, OpenRouter and Claude behind a gateway, `prompt_cache_key` for OpenAI's own API, nothing for providers that cache by themselves; law in `CachingLawsTest`); every tool of ours returns plain text (`converter = PlainText.class`; `Agents.PLAIN` lists them, so only another tool's output is unquoted); instructions files are cut after a whole line with a notice that says where the rest is (`Cut`, `Agents.MAX_RULES` 32,000 characters, nested ones 16,000; laws in `CutLawsTest`), `read_file` gives at most 50,000 characters and says where to read on, and `grep_files` stops at 200 matches or 20,000 characters and says so. Measured on the script: 310,607 input tokens billed before, 66,937 after. The agent runs on AgentScope's `HarnessAgent` ([0052](0052-harness-agent.md)). A sub-agent may run on a cheaper model than the session's (`model:` in its agent file, [0033](0033-sub-agents.md)), and what it costs is its own: its calls' `Usage` arrives inside `Within`, so it is counted in its own `Session.SubAgent`'s usage and never in the session's, and `SubAgentsView` shows each sub-agent's context and tokens written beside its model (`SubAgentsView.spent`; law in `SubAgentsViewLawsTest`). Usage is shown in tokens as the backend reports them, no price is made up ([0031](0031-context-usage.md)).
