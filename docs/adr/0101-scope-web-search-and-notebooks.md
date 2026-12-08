# 101. Web search and notebook cells for Lotuspad's own agent

> Vietnamese reader copy: [0101-scope-web-search-and-notebooks.vi.md](0101-scope-web-search-and-notebooks.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad's own agent (the AgentScope backend, `lotus.agent.scope`) runs on Anthropic and on OpenAI-compatible services, and should do what Claude Code does. It could fetch a page (`web_fetch`) but not search the web, so it guessed at addresses or answered from what the model remembered. It read a Jupyter notebook as raw JSON and could only change one with `edit_file` on that JSON, where a wrong quote breaks the file and one cell's edit rewrites nothing else only by luck. Two more questions were open: whether it gets the user's slash commands and plugins from the shared setup (ADR 0082), and whether an OpenAI-compatible model's streamed reasoning shows as thinking.

## Decision

### `web_search`

- **A tool beside `web_fetch` in `WebTools`.** It takes a query and a count (default 8, at most 20) and returns a ranked list: a heading with the query and engine, then each hit numbered, with its title, address and snippet. Each part is cut (title 200, address 500, snippet 400 characters), so the result is never longer than `Searches.bound(count)`. The engine's answer is read only up to 1 MiB, under the same 30-second deadline as a fetch, and redirects are not followed. Only the query leaves the machine.
- **Three engines, chosen in Settings › Agent** (`AgentSettings.Search`, kept in `agent.properties` as `search=`):
  - **DuckDuckGo** is the default and needs no key, so a fresh install can search. It uses the HTML endpoint (`html.duckduckgo.com/html/?q=`). Each `result__a` link and the `result__snippet` after it make a hit. The address is taken out of DuckDuckGo's `uddg` redirect, and ads (links back to DuckDuckGo) are left out. A page with no results, or status 202, means DuckDuckGo may be refusing automated searches for a while: the result says so and names the keyed engines.
  - **Brave Search** (`api.search.brave.com/res/v1/web/search`, key in `X-Subscription-Token`) and **Tavily** (`POST api.tavily.com/search`, key as a bearer token) each take the user's key.
- **The key is a secret, not a setting.** It is kept in the secrets store of ADR 0095 (`Secrets`: the system keyring, else `secrets.json` mode 600), under service `lotuspad.web-search` and the engine's name as account. It is never in `agent.properties`. `Agents.of` gives `WebTools` a lookup into `Secrets.platform`, read at each search. A locked keyring reads as no key, which the result names with where to set one. The key goes only into that request's header or body. An answer of 401 or 403 says the key was refused, and a keyed engine's error body is not echoed.
- **Pure core.** `Searches` builds each engine's request, parses each engine's answer and renders the list. `WebTools` only sends and reads.
- **Asked about like `web_fetch`.** It is in neither `READS` nor `EDITS`: it is asked about in the Ask and Edits modes, refused in Plan mode, and runs unasked in Auto. "Always allow" adds `tool:web_search`.
- **Anthropic's server-side web search tool is not used.** AgentScope 2.0.5 sends Anthropic only custom tools, each with an input schema (`AnthropicToolsHelper`). Its response parser keeps only text, `tool_use` and thinking blocks, so a `server_tool_use` and its `web_search_tool_result` would be dropped. They would then not go back in the next request, which the API needs for the result's citations and encrypted content. Sending the tool through extra body parameters would clash with the `tools` array AgentScope writes. Doing it cleanly needs AgentScope to model server tools. Until then, Anthropic uses the same `web_search` as every other provider.

### Notebooks

- **`read_file` on an `.ipynb` shows the cells.** Each cell comes with its index (from 0), id, type, execution count, source, and outputs as text:
  - a stream's text;
  - a result's `text/plain`, or the names of the other media types;
  - an error's name, value and traceback without ANSI colours.

  Each cell's outputs are cut at 2,000 characters, the whole at `read_file`'s 50,000. For a notebook, `offset` and `limit` count cells, and the end of the result says where to read on. A file that is not a notebook's JSON reads as lines, as before.
- **`notebook_edit` changes one cell.** It replaces a cell's source (and its type if asked), inserts a new cell after the one named (first when none is named), or deletes one. A cell is named by `cell_id` or `index`.
- **Only the touched cell's bytes change.** `Notebook` does not parse and rewrite the file. A small scanner finds where each cell of the top-level `cells` array starts and ends, and the edit replaces that span (and the separator beside it, for an insert or a delete). Key order, indentation, metadata and the other cells keep their bytes.
  - A new or rewritten cell is written in the file's own indentation (found from the first cell or the top-level keys) and in Jupyter's key order, with `\u` escapes in small hex as Jupyter writes them.
  - A new cell gets an eight-digit hex id when the notebook's format (4.5 or later) has ids.
  - Outputs of a replaced cell stay as they are, so running the notebook renews them.
- **The same path as any edit.** `notebook_edit` is in `EDITS` (`Agents` and `Permissions`), so the Edits mode runs it unasked and `edit:` rules cover it. It reports `FileChange`s through the same listener as `edit_file`, and after-edit hooks and the language server's problems follow it. The chat shows it as an edit of the file: the new source as added lines in the card and the approval, "Delete cell N" for a delete.

### What was checked

- **Commands and plugins: nothing was missing.** `Agents` reads skills, commands and subagents through `SkillFiles`, which reads the user's folders, the project's (`.claude` and `.lotuspad`) and every enabled plugin's (named `plugin:name`, with `${CLAUDE_PLUGIN_ROOT}` put in), filtered by the switches for Lotuspad's own agent (`Target.LOTUS`). That is the inventory `SetupStore.read` hands `Effective` and `Projection` for Claude Code. Slash commands come from the same `SkillFiles` (`Harness.listCommands`, `Skills.invocable`) and are expanded into the request. MCP servers come from `setup.resolved(snapshot.effective(Target.LOTUS))`.
  - One difference stays: a plugin's own hooks. Claude Code runs them because it loads the plugin folder, while Lotuspad's agent runs only the after-edit hooks of `~/.lotuspad/hooks.json`. The lifecycle hooks are ADR 0102's work.
- **Reasoning from OpenAI-compatible services: it already showed.** AgentScope's OpenAI parser maps a delta's `reasoning_content` (DeepSeek, DashScope) and `reasoning` (OpenRouter, vLLM, through a JSON alias) to `ThinkingBlock`s, and OpenRouter's `reasoning_details` text too. `Agents` turns the `ThinkingBlockDeltaEvent`s into `AgentEvent.Thinking`, as for Anthropic. A test streams both fields from a loopback server and finds them as one `Session.Thought` before the reply.

## Laws and tests

- `NotebookLawsTest`, over generated notebooks of every indentation (one space, two, four, a tab, one line) and sources with quotes, escapes and non-ASCII text:
  - a replaced cell reads back with its source and type, and the text before and after its span is unchanged;
  - replacing a cell with its own source and type gives the file back;
  - an insert then a delete of the new cell gives the file back byte for byte;
  - an insert or a delete keeps every other cell's text in order;
  - an id names the cell its index does.

  On a saved notebook: how it reads, an edit that changes only that cell, a new cell in Jupyter's layout, and the only cell deleted and another added.
- `SearchesLawsTest`:
  - a DuckDuckGo page, a Brave answer and a Tavily answer made from any list of hits read back as that list, the ad left out;
  - the rendered result stays within `bound(count)` and lists at most `count` hits;
  - text that is no engine's answer reads as no hits.

  On saved answers: DuckDuckGo's page (ten hits, entities decoded), Brave's and Tavily's.
- `WebSearchTest`: each engine against a loopback server (method, address, where the key goes), a missing key, a refused key not echoed, DuckDuckGo refusing. One search against DuckDuckGo itself, skipped when offline.
- `ScopeParityTest`:
  - `notebook_edit` is asked about in Ask mode, writes only after the yes, and is reported as a `FileChange`;
  - in Edits mode it runs unasked;
  - `read_file` shows a notebook's cells;
  - an OpenAI-compatible stream's `reasoning_content` and `reasoning` arrive as thinking.
- `AgentSettingsLawsTest`: the engine is written and read back, and kept by every `with…`.
