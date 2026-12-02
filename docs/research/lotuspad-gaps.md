# Lotuspad's gaps: a real code editor and an agentic environment

> Vietnamese reader copy: [lotuspad-gaps.vi.md](lotuspad-gaps.vi.md).

What Lotuspad lacks next to [Zed](https://zed.dev) as a code editor and [opencode](https://opencode.ai) as
an agentic development environment. December 2026, at commit `a1c3d76`.

Method: reading `lotus-pad`, `lotus-agent` and the editor in `lotus-core` and `lotus-api`, and searching
the sources by keyword. The app was not run for this list, so a feature present under an unexpected name
could be listed as missing. Check an item against the code before building it.

Three foundations are missing: a text model for the editor, git and a terminal inside the app, and stored
agent sessions.

## What changed since the list was written

Updated 2026-12-02. Three things closed or changed some items; each one is marked where it stands below.

- `main` moved to `f0e509b`: the agent's side panel became Projects (every folder opened, kept across
  launches, with its git branch and the repository's worktrees). Read from the commit, not checked by hand.
- Branch `integrate/haiku-batch` (at `8f1d94c`, cut from `f0e509b`, since merged into `main`)
  holds the first wave of small tasks: line commands, Go to Line, the `multi_edit` tool, more instruction
  files for the agent, and four more language-server requests. The `task/*` branches of that wave were
  merged into it and deleted. The task list and its status are in [lotuspad-plan.md](lotuspad-plan.md).
- Branch `integrate/sonnet-batch` (**merged into `main` at `48df2cf`**, not pushed) holds
  everything done so far: the branch above, the second wave (`integrate/wave2`) and four tasks of the
  third. Beyond the items marked below, it changes these:
  - A5: auto-closing brackets and quotes, the matching bracket (⌃M jumps to it) and toggle comment (⌘/)
    are done.
  - A10: rename symbol (⇧F6) and code actions (⌥Enter) are done. Inlay hints and semantic tokens are left.
  - A14: regex, match case, whole word and in selection are done.
  - A16: commands, the key map and the menu bar are data in one registry (`PadCommands`). There is no
    palette and no key map file for the user yet.
  - A17: Go to Symbol in the file (⇧⌘O) and in the project (⌘T) are done. Go to Line is ⌘L, not ⌃G.
  - A2, A9, A18, A19: the decisions and pure types exist (`Rope`, `Delta`, `Change`; tree-sitter chosen;
    `lotus-git`; `lotus-process` and the VT parser). Nothing of them shows in the app yet.
  - B1: sessions are kept in `~/.lotuspad/sessions` and reopen from History. The model does not remember
    a reopened session.
  - B7: `web_fetch` is done.

One item was wrong when written: B14 said providers other than the default needed the properties file.
The settings screen already offers Anthropic, OpenAI-compatible (with an address) and Codex.

## A. Next to Zed (code editor)

### Editor core (`Node.Editor`, `Interaction.Area`, `TextEdit`)

1. **One caret.** No multiple cursors, column selection, or "select next occurrence" (⌘D).
2. **The text is one `String`.** Each keystroke sends the whole string through `onChange`, undo keeps
   whole `TextEdit` snapshots, and files stop at 16 MB (`Disk.MAX_BYTES`). It needs a rope or piece table
   and undo by delta.
3. **No soft wrap.** One line of text is one line on screen, so Markdown and long lines are hard to read.
4. **No code folding.**
5. **No bracket or comment commands**: auto-closing brackets, highlighting the matching pair, jumping to
   it, toggling a comment (⌘/).
6. ~~No line commands~~ **Done**: move (⌥↑ ⌥↓), duplicate (⇧⌥↑ ⇧⌥↓), delete
   (⇧⌘K) and join (⌃J, macOS only).
7. **No split panes.** One editor is shown at a time, and tabs cannot be dragged into a new order.
8. **UTF-8 only.** No choice of encoding, no viewer for images or binary files.

### Syntax

9. **Five hand-written lexers** (`c`, `hash`, `json`, `md`, `xml`) with keyword tables (`Languages`). No
   tree-sitter and no TextMate grammars (only TextMate *themes* are imported). So no exact colouring, no
   outline, no selection by syntax node, and no embedded languages (JSX, code blocks in Markdown).

### Language servers

`LanguagePort` has completion, hover, definition, references, format and diagnostics.

10. **Missing requests**: rename symbol, code actions and quick fixes, document and workspace symbols
    (outline, ⌘T), inlay hints, semantic tokens. **Done**: signature help
    (⇧⌘Space, and after `(` or `,`), document highlight, go to implementation (⌘F12) and to type (⌥F12).
    Signature help does not mark the active parameter yet.
11. **Whole-text sync.** `change(...)` sends the full text; no incremental sync.
12. **Servers are not installed for the user** (only a hint such as `brew install jdtls`), and a project
    cannot configure its servers.
13. **No format on save**, no `.editorconfig`, no trimming of trailing whitespace.

### Search and navigation

14. **Find is plain text, ignoring case** (`Search`). No regular expressions, whole word, case-sensitive
    search, or find in selection.
15. **No find and replace across the project.** Only the agent has `grep_files`.
16. **No command palette, no editable key map, no Vim mode.**
17. **No breadcrumbs, outline panel or go to symbol.** Go to Line (⌘L, `line` or `line:column`) is
    **done**; the list of recent projects came with `f0e509b` (the Projects
    panel).

### Git

18. **Nothing in the editor**: no diff marks in the gutter, blame, staging and commit panel, branch
    switcher, git status in the folder panel, or diff against HEAD. Since `f0e509b` the Projects panel
    shows a project's branch and its worktrees, and opens one as the working folder; that is all.

### Terminal, tasks, debugging

19. **No built-in terminal.** "Open in Terminal" opens another app.
20. **No task runner, no test runner, no debugger (DAP).**

### Platform

21. **No autosave and no hot exit.** Quitting loses unsaved tabs and the window's layout.
22. **One window, one folder.** No multi-root workspaces, no second window.
23. **No extensions.** Languages and themes are compiled in, apart from imported themes.
24. **Packaged for macOS only**, unsigned, with no updater; accessibility is planned (`lotus.platform`).
25. **No inline AI**: no edit prediction, no inline assist (⌘K on a selection).

## B. Next to opencode (agentic environment)

### Sessions

1. **Sessions live in memory.** Quitting loses them; no resume, fork, share or export.
2. **`Compact` compacts nothing.** It starts a new session (`h.fresh(...)`). No summary of the context,
   no automatic compaction near the limit.
3. **No checkpoints, undo or revert.** `FileChange` holds the text before and after, but a turn or a file
   cannot be rolled back, and hunks cannot be accepted or rejected one by one.
4. **Changes made through the shell are not recorded**: `sed -i` and `git checkout` do not reach the
   change list (see `agent-harness.md`).
5. **No worktree made for a session**, so sessions do not run in parallel in isolation by themselves.
   Since `f0e509b` the user can open an existing worktree as the working folder, and a session that has
   started keeps its own folder. Whether two sessions in two worktrees can run at once was not checked.
6. **No message queue** while the agent runs, and an earlier message cannot be edited or sent again.

### Tools

7. **Seven tools**: `read_file`, `list_files`, `glob_files`, `grep_files`, `write_file`, `edit_file`,
   `execute`. Missing: web fetch and search, a todo list, background commands (a dev server). An eighth,
   `multi_edit` (several replacements in one file, all or nothing), is **done**.
8. **The agent does not use the language servers.** Diagnostics after an edit, definition and references
   exist in the editor but are not offered to the agent.
9. **No MCP.**
10. **No subagents and no custom agents** (build, plan, review, each with its prompt, permissions and
    model). There are four permission modes.
11. **No skills, no slash commands or custom commands.**

### Context and input

12. **No `AGENTS.md` in subfolders.** **Done**: the user's own
    `~/.lotuspad/AGENTS.md` is read first, then the root `AGENTS.md`, or the root `CLAUDE.md` when there
    is none.
13. **No image attachments.** A mention is a file or a folder: no selection, diagnostics, symbol or git
    diff.

### Models and permissions

14. **Cost is not shown**, only tokens. (Corrected: the settings screen already has Anthropic,
    OpenAI-compatible with an address, and Codex. A provider outside those needs a new dependency.)
15. **The Codex backend never asks** (see `Codex.java`), so the two backends behave differently.
16. **Permissions are command patterns.** No rules per tool or path, no "always allow" on the approval
    card, no sandbox.
17. **No hooks** (run a formatter or the tests after an edit).

### Architecture

18. **The agent runs inside the UI process.** No server, headless mode or command line like
    `opencode serve`, and no ACP to host other agents.
19. **Review is thin.** A diff opens in a dialog: no multi-file diff, no line comments sent back to the
    agent, no commit or pull request from a session.

## Suggested order

The tasks, their sizes and who is working on what are in [lotuspad-plan.md](lotuspad-plan.md).

1. **Editor foundation**: rope buffer and delta undo, multiple cursors, soft wrap, brackets and comments,
   regex find, project search, command palette.
2. **Agent foundation**: stored sessions, revert by turn, real compaction, diagnostics from the language
   servers for the agent, MCP.
3. **Git and a built-in terminal**: these unlock worktrees, review, commits and background commands.
4. **Tree-sitter and the rest of LSP**: rename, code actions, symbols, incremental sync.
5. **Subagents, skills, slash commands, extensions, Windows and Linux packages.**
