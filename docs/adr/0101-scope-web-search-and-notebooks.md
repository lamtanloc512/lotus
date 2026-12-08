# 101. Web search and notebook cells for Lotuspad's own agent

> Vietnamese reader copy: [0101-scope-web-search-and-notebooks.vi.md](0101-scope-web-search-and-notebooks.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad's own agent (the AgentScope backend, `lotus.agent.scope`) runs on Anthropic and on OpenAI-compatible services, and should do what Claude Code does. It could fetch a page (`web_fetch`) but not search the web, so it guessed at addresses or answered from what the model remembered. It read a Jupyter notebook as raw JSON and could only change one with `edit_file` on that JSON, where a wrong quote breaks the file and one cell's edit rewrites nothing else only by luck. Two more questions were open: whether it gets the user's slash commands and plugins from the shared setup (ADR 0082), and whether an OpenAI-compatible model's streamed reasoning shows as thinking.

## Decision

### `web_search`

- **A tool beside `web_fetch` in `WebTools`.** It takes a query and a count (default 8, at most 20) and returns a ranked list: a heading with the query and engine, then each hit numbered, with its title, address and snippet. Each part is cut (title 200, address 500, snippet 400 characters), so the result is never longer than `Searches.bound(count)`. The engine's answer is read only up to 1 MiB, under the same 30-second deadline as a fetch, and redirects are not followed. Only the query leaves the machine.
- **Three engines, chosen in Settings › Agent** (`AgentSettings.Search`, kept in `agent.properties` as `search=`):
  - **DuckDuckGo** is the default and needs no key, so a fresh install can search. It uses the HTML endpoint (`html.duckduckgo.com/html/?q=`). Each `result__a` link and the `result__snippet` after it make a hit. The page is read in one forward pass over its tags, remembering where the next `>`, `</a>` and `</div>` are, so its cost is linear in its length whatever it holds (1 MiB in well under 100 ms). The address is taken out of DuckDuckGo's `uddg` redirect, and ads (links back to DuckDuckGo) are left out. A page with no results, or status 202, means DuckDuckGo may be refusing automated searches for a while: the result says so and names the keyed engines.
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

  Each cell's outputs are cut at 2,000 characters, and the whole is never longer than `read_file`'s 50,000: a cell too long for the room left is the last shown, cut inside (its source, and its outputs to a quarter of the room), and the cut is named. For a notebook, `offset` and `limit` count cells, and the end of the result says where to read on. A file that is not a notebook's JSON reads as lines, as before.
- **`notebook_edit` changes one cell.** It replaces a cell's source (and its type if asked), inserts a new cell after the one named (first when none is named), or deletes one. A cell is named by `cell_id` or `index`.
- **Only the touched cell's bytes change.** `Notebook` does not parse and rewrite the file. A small scanner finds where each cell of the top-level `cells` array starts and ends, and where each key of a cell does.
  - A replace changes only the members it must: `source`, and for a new type `cell_type` and the keys that type needs or forbids. Every other member keeps its text, numbers as written included (`1e-05` stays `1e-05`). A replace with what the cell already holds changes nothing.
  - A cell that becomes code loses `attachments` and gets `outputs: []` and `execution_count: null` if it has none; a cell that stops being code loses `outputs` and `execution_count`.
  - An insert or a delete changes one cell's span and the separator beside it. Key order, indentation, metadata and the other cells keep their bytes.
  - What is written uses the file's indentation (found from the first cell or the top-level keys), its line ending (that of its first line, so a CRLF notebook stays CRLF), Jupyter's sorted key order, and `\u` escapes in small hex as Jupyter writes them.
  - Numbers JSON has no name for (`NaN`, `Infinity`, `-Infinity`), which Python's `json` writes, read as numbers. A file that still does not read as JSON is left as it is, and the tool says so.
  - The written cell is checked before the file is written: a valid cell type, a metadata object, a source of text or lines, an id when the format (4.5 or later) has ids, and only the keys its type allows. An edit that would leave it invalid is refused with the reason.
  - A new cell gets an eight-digit hex id when the notebook's format has ids. So does a replaced cell that has none in such a format (a notebook upgraded to 4.5 without ids): the replace makes it valid rather than being refused for a fault the edit did not make.
  - Outputs of a replaced cell stay as they are, so running the notebook renews them.
- **The same path as any edit.** `notebook_edit` is in `EDITS` (`Agents` and `Permissions`), so the Edits mode runs it unasked and `edit:` rules cover it. It reports `FileChange`s through the same listener as `edit_file`, and after-edit hooks and the language server's problems follow it. The chat shows it as an edit of the cell:
  - When the call arrives, before it runs, Lotuspad's agent reads the notebook and adds two fields to the input the chat shows (not to what the model sent): `cell`, the edit and its cell by place, id and type ("Replace cell 2 · id c9d0e1f2 · code, as raw", "Insert a code cell after cell 0 · …", "Insert a code cell first", "Delete cell 2 · …"), and `old_source`, the source it replaces or deletes, cut to 2,000 lines (as many as a card shows) and 50,000 characters. Fields of those names the model sent are dropped first, so a card never shows the model's own claim about the cell. The context estimate counts the input without the two fields (`CellEdit.sent`), as the model sent it.
  - The cell a card names is the cell the tool touches, or the call is refused. All calls of a step end before the first runs, so an earlier call can move or rewrite the cell a later card named (an insert, then a replace of `index 2`). When it previews a call, `ProjectTools` keeps the named cell's id and a SHA-256 of its source (`Notebook.Seen`), by notebook and by the `cell_id` or `index` named. When the call runs, the cell found there must match one kept for that name; if not, nothing is written and the tool says the cell moved or changed, so the model reads again and names it anew. A cell named by id is followed wherever an insert moved it. A subagent's calls are previewed and checked the same way; a call no card previewed (a direct call in a test) runs unchecked, and the store keeps at most 256 names.
  - A cell beside an element of `cells` that is not an object is previewed from the cell the edit finds, so a card is never empty while its edit writes.
  - The approval and the card show `cell`, then a diff of `old_source` against the new source: every line of a delete as removed, every line of an insert as added.
  - `edit_mode` is read by one rule, `lotus.agent.CellEdit.named`, in the tool and in the card: none or blank is replace, otherwise the name without surrounding space and case.

### What was checked

- **Commands and plugins: nothing was missing.** `Agents` reads skills, commands and subagents through `SkillFiles`, which reads the user's folders, the project's (`.claude` and `.lotuspad`) and every enabled plugin's (named `plugin:name`, with `${CLAUDE_PLUGIN_ROOT}` put in), filtered by the switches for Lotuspad's own agent (`Target.LOTUS`). That is the inventory `SetupStore.read` hands `Effective` and `Projection` for Claude Code. Slash commands come from the same `SkillFiles` (`Harness.listCommands`, `Skills.invocable`) and are expanded into the request. MCP servers come from `setup.resolved(snapshot.effective(Target.LOTUS))`.
  - One difference stays: a plugin's own hooks. Claude Code runs them because it loads the plugin folder, while Lotuspad's agent runs only the after-edit hooks of `~/.lotuspad/hooks.json`. The lifecycle hooks are ADR 0102's work.
- **Reasoning from OpenAI-compatible services: it already showed.** AgentScope's OpenAI parser maps a delta's `reasoning_content` (DeepSeek, DashScope) and `reasoning` (OpenRouter, vLLM, through a JSON alias) to `ThinkingBlock`s, and OpenRouter's `reasoning_details` text too. `Agents` turns the `ThinkingBlockDeltaEvent`s into `AgentEvent.Thinking`, as for Anthropic. A test streams both fields from a loopback server and finds them as one `Session.Thought` before the reply.

## Laws and tests

- `NotebookLawsTest`, over notebooks the test writes itself as Python's `json` does (not with `Notebook`'s writer): one space, two, four, a tab or one line; ASCII-only or not; LF or CRLF; formats 4.0 to 4.5, ids only from 4.5; `NaN`, `Infinity`, `1e-05`, `1E+300` and long integers in metadata and outputs; code cells with outputs, markdown cells with attachments; sources with control characters, quotes, escapes, surrogate pairs and any well-formed text:
  - every generated notebook is valid, so the laws start from valid ones;
  - a replaced cell reads back with its source and type, the text before and after its span is unchanged, its other members keep their text, and the notebook stays valid in its line ending;
  - replacing a cell with its own source and type gives the file back;
  - an insert gives a valid notebook, the new cell with an id exactly when the format has ids, and a delete of it gives the file back byte for byte;
  - an insert or a delete keeps every other cell's text in order;
  - an id names the cell its index does;
  - what `read_file` shows is never longer than the characters it is given (1,000 to 60,000), with a cell of up to 50,000 characters in it.

  On a saved notebook: how it reads, an edit that changes only that cell, a new cell in Jupyter's layout, the only cell deleted and another added, what the approval says for each mode, a 200,000-character cell cut to the bound, a CRLF notebook kept CRLF, a notebook with `NaN` still read and a new cell given its id, JSON that does not read left alone, a cell's keys following its new type both ways, and numbers in a replaced cell kept as written.
- `NotebookPreviewTest`: an insert then a replace of `index 2` in one step refuses the replace and writes nothing; a cell named by id is followed after an insert; the same cell rewritten twice in one step refuses the second; the model's own `cell` and `old_source` dropped with or without a preview; a cell beside a non-object previewed by id and by index; `old_source` cut to 2,000 lines and 50,000 characters; and the laws that a cell looks the same to its card exactly when its source is the same, and that a replaced cell with no id in format 4.5 becomes valid with the new id. `CellEditLawsTest`: `sent` of `shown` is the length of what the model sent.
- `SearchesLawsTest`:
  - a DuckDuckGo page, a Brave answer and a Tavily answer made from any list of hits read back as that list, the ad left out;
  - the rendered result stays within `bound(count)` and lists at most `count` hits;
  - text that is no engine's answer reads as no hits.

  On saved answers: DuckDuckGo's page (ten hits, entities decoded), Brave's and Tavily's. Seven hostile pages of 1 MiB (marks with no tags, links never closed, thousands of `<` with no `>`) each parse in under 50 ms.
- `WebSearchTest`: each engine against a loopback server (method, address, where the key goes), a missing key, a refused key not echoed, DuckDuckGo refusing. One search against DuckDuckGo itself, skipped when offline.
- `ScopeParityTest`:
  - `notebook_edit` is asked about in Ask mode with `cell` and `old_source` in the input the chat shows, writes only after the yes, and is reported as a `FileChange`;
  - in Edits mode it runs unasked;
  - `read_file` shows a notebook's cells;
  - an OpenAI-compatible stream's `reasoning_content` and `reasoning` arrive as thinking.
- `HarnessTest` (Lotuspad): the approval of a delete names the cell and shows all its source; that of a replace shows the diff; `notebookLines` reads each mode by `CellEdit`'s rule.
- `AgentSettingsLawsTest`: the engine is written and read back, and kept by every `with…`.
