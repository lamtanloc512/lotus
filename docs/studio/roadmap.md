# Lotus Studio: moving Lotuspad over

> Vietnamese reader copy: [roadmap.vi.md](roadmap.vi.md). Keep both in sync in the same commit.

Lotus Studio (ADR 0110) takes Lotuspad's features one at a time, in the order below. A step lists the `lotus-pad`
files it copies from and how messages from outside come in, when they do (the `Inbox`, through CDI events). Each step
ends with its handler's tests, an end-to-end `@QuarkusTest`, PNGs looked at, and this list updated.

A library that `lotus-pad` keeps in a subpackage (`syntax`, `text`, `markdown`, `lsp`, …) is copied when the first
step needs it, into the layer its code belongs to: pure parsing and rules into `domain`, I/O into `infrastructure`.
They are not shared as a module yet: `text` reads `lsp`, which reads `lotus.agent`, so sharing one would bring the
agent with it.

## Done

| Step | What | From `lotus-pad` |
|---|---|---|
| 1 | Select Color Theme: bundled looks, Follow system, VS Code theme files | `ThemePicker`, `Themes` |
| 2 | Folder panel: ⌘O, a tree that follows the disk, the last folder opened again | `Tree` (plain folders), `FolderWatcher`, `Lotuspad.chooseFolder` |
| 3 | Editor: tabs, editing, ⌘S, ⌘W asking before unsaved edits are lost, line breaks kept | `Pad.Tab`, `Saves`, `Unsaved`, `files/Disk` (UTF-8 only) |
| 4 | Syntax colours: a tab's language from its file name, colours from the worn look (bundled or an imported VS Code theme), pairs, comments and indent; another theme recolours open files | `syntax/` (`Languages`, `LanguageCatalog`, in `domain.syntax`), `PadView.editor`, `EditorLook` (colours only; the settings are step 11) |
| 7 | Key map with chords (⌘K ⌘T) and the user's `keymap` file, command palette ⇧⌘P | `commands/`, `PadCommands`, `UserKeys`, `Palette` |
| 8 | Go to File ⌘P: the open folder's files by fuzzy match, best first, letters marked, files shown lately first; the index walked once per change on disk (at most 20,000 files, build output and hidden files left out), typing narrows the last matches | `QuickOpen`, `files/Globs`, `Disk.index`, `Search.files` |
| 5 | Status bar (caret, selection, language, encoding, line breaks, indent, the notice); a file opens at its top; files read in UTF-16 by its mark, UTF-8, else Windows 1252, saved in the charset they were read in (refused, naming the character, when one does not fit); Reopen and Save with Encoding from the bar; pictures in a tab of their own that zooms | `StatusBar`, `Encodings`, `files/Disk` (`decode`, `encode`, in `domain.encoding`), `Pictures`, `PadView.picture` |
| 6 | Open files follow the disk: a tab without edits takes the new text, a tab with edits asks Reload or Keep Mine, a deleted file's tab keeps its text and saving writes it again; the watcher follows the folders of open files too | `Pad` (reload), `Unsaved` |
| 14 | Terminal panel under the editor (`` ⌃` `` toggles, `` ⌃⇧` `` a new shell; tabs, scrollback, a drag to resize), Run Task ⇧⌘R over the project's package.json scripts, Maven, Gradle, make, Cargo, Go and Python tasks, Run Tests, Rerun Last Task; a task runs in the login shell's environment; output parsed off the UI thread, at most one screen per frame | `Terminals`, `Tasks`, `terminal/` (`lotus.process`) |
| 9 | Find and replace: the find bar over the shown file (⌘F, ⌥⌘F with replace; ⌘G and ⇧⌘G round the file; match case, whole word, regular expression; matches marked and counted; Replace and Replace All in the tab, undoable), and the sidebar's Search page (⇧⌘F): the open folder's files as Go to File indexes them, searched off the UI thread once typing rests, bounded in files, file size and matches, stopped when the query changes; results grouped by file open at the match; Replace All changes open tabs in memory and rewrites the other files in their own charset and line break | `FindBar`, `ProjectSearch`, `text/Search` | search results |
| 10 | Folder panel menus: New File, New Folder, Rename (a renamed file's tab follows it), Move to Trash and Delete (both ask first; an open tab shows the file gone), Reveal in Finder, Copy Path and Copy Relative Path, and ⇧F2, ⌘K R and Reveal Active File in Project Panel; the tree read as a project: the project's row with its build's name, modules, source, test and resources roots, compact packages, each file's picture in the tree and the tabs, Collapse All and an options menu; External Libraries under the project (Go modules and SDK, Node packages, Cargo crates, a Python venv). Java's jars from the language server and read-only library files came with step 15 | `Menus`, `Alerts`, `Tree`, `files/Builds`, `files/Libraries`, `files/Ecosystems`, `files/FileSymbols` |
| 11 | Settings page (⌘,; General, Editor, Panels, search; each setting applies at once and is kept, with the folder panel's options); a save reads the `.editorconfig`, formats when Format on save is on (no formatter until step 15; `FormatText` waits for it), trims and ends with a line break as the settings and the `.editorconfig` say, and takes the line break and charset it names; a file opened takes its indent and line break; autosave a second after typing rests; hot exit: ⌘Q or the close button keeps the unsaved files, or asks first when they are not kept, and the next launch opens them again; workspace restore per folder: tabs, the one shown, carets, scroll and folds, unfolded folders, the terminal and Search panels; both files written atomically off the UI thread, and what typing left written at shutdown. The find bar's toggles are not kept, as Lotuspad does not keep them | `Settings*`, `Prefs`, `Saves`, `SaveFixes`, `files/EditorConfig`, `HotExit`, `Workspace` |
| 13 | Git: diff marks in the gutter that follow each edit and are made exact when typing pauses; tints in the folder panel; the sidebar's Git page beside Files and Search (an activity bar chooses): changes as a list or a tree, grouped, staging and unstaging files and, in the diff dialog, hunks; commit and amend; switch or make branches; fetch, pull, push or publish; history with each commit's files; the caret line's blame after its text; Compare with HEAD. The status is read off the UI thread once things stay quiet, after a change on disk, a save or a change in the repository's git folders (a commit made outside); Project search leaves out the files git ignores. Discard, stash, file history and permalinks are left for later | `Changes`, `GitPanel`, `GitTree`, `Blame`, `FileGit` (`shortId`, `date`; `lotus.git`) |
| 12 | Split panes: Split Right ⌘\\ and Split Down ⌘K ↓, a tab strip per pane, a divider that drags, tabs dragged to reorder, into another pane or onto a pane's edge to split it, ⌘W in one of two panes showing a file only takes it out of that pane, Close Pane, Focus Next and Previous Pane (⌘K ⌘→, ⌘K ⌘←), a press in a pane focuses it; the find bar, the disk's bar and the status bar follow the focused pane; each pane's editor keeps its caret, scroll and undo across splits; the workspace keeps the split (its file is version 2, and version 1 still reads). Lotuspad's preset layouts (Two Columns, …) and its bottom dock are left out | `Panes` |
| 15 | Language servers: the open files told to their servers (opened, edited, saved, closed), the servers set up by `servers.json` as in Lotuspad, a language with none installed said once, Restart Language Servers; problems underlined, counted in the status bar with the caret line's message, F8 and ⇧F8; completions as typed or on ⌃Space, filtered, filled in when chosen, with the chosen one's documentation; hover cards read as Markdown, kept while the pointer is on the word or the card; Go to Definition, Declaration, Type Definition, Implementation (F12 and its kin) and ⌘-click with the name underlined, Find References, several places listed at the caret, Go Back and Forward; rename (F2) and code actions (⌘.), an edit across files made in memory for open files and on disk for the others; Go to Symbol in file (⇧⌘O) and project (⌘T); Format Document (⇧⌘I) and Format on save. The servers Studio fetches itself: a Java, Scala or Kotlin file with no server installed fetches one into `~/.lotus-studio/servers` by itself (JDT LS, Metals, kotlin-lsp; the same publishers, checksums, folders per version and own Java as Lotuspad), a pinned notification and the status bar following the fetch, the waiting files given to the server when it is ready, an update starting the servers again; rust-analyzer and clangd offered with an Install button, another language with its install line, run in a terminal tab, and a command that ends well looks for the servers again; notifications in the corner (`Toasts`) in place of the status bar's notice, a server in trouble named in the bar with the servers' menu; the Language servers page (Settings › Languages & Tools: install, update, remove, choose the managed one or the one on the PATH, copy the install line, automatic installs on or off; Language Servers… in the palette); a project's `servers.json` that runs a program asks first (Trust, Not now), the answer kept in `~/.lotus-studio/trusted.json`. Then the rest of the step: results tabs in the editor area for references, calls, places and problems, grouped by file with excerpts, a filter, folds and pins, the status bar's counts opening the Problems tab, which follows the servers; Show Usages and a short choice of definitions as popups at the caret; incoming and outgoing calls; signature help on `(` and `,` and by hand (Show Signature); the other uses of the symbol at the caret marked once it rests; Format Selection of the touched lines; ⌘-click on an import path (Go, TS/JS, Python, the JVM languages, Rust, C/C++, C#, Swift and more) underlining the whole path and following it to its definition or the server's document link; Open Language Server Settings (the project's `servers.json`, made from a template when missing); a Java project's External Libraries (ADR 0100): the JDK's sources once the Java server is ready, and the jars of its class path in Maven, Gradle or Jars, each opened as a read-only folder of its sources jar when there (at most 32 archives open), a type in it opened through the server's source and any other file as a kept copy; library files read-only, Save saying so; Copy Diagnostics in the palette. Then: Open Log in the servers' menu, Reveal Package (a ⌘-click on a Java `package` or `import` line reveals its folder, the project's or the JDK's sources'), inlay hints and semantic colours (ADR 0139) | `lsp/` (in `domain.lsp` and `infrastructure.lsp`), `Code`, `StatusBar`, `Symbols`, `References`, `ReferencesView`, `Problems`, `ImportPaths`, `markdown/`, `MarkdownView`, `Servers`, `Toasts`, `Trusting`, `files/Archives`, `lsp/Classpaths`, `Diagnostics` |
| 16 | Markdown preview beside the editor (⌘K V, Open and Close Markdown Preview): the shown file's text as edited, read again only when it changes (memoized on the text's identity, unchanged blocks keep their nodes); fenced code coloured by its language; a web link opens in the browser, a relative link opens its file. Extensions: install a `.vsix`, a `.lotusext` or a folder, or a colour theme from Open VSX (search as typed, checked against the registry's SHA-256, capped at 64 MB); packages unpack into a fresh folder that no entry may leave (zip slip), capped in bytes and entries; installed themes join Select Color Theme with its live preview, which opens after an install; Show Installed Extensions removes one. Mermaid diagrams are drawn as code, a registry listing's details and its themes previewed before install are left for later | `markdown/` (no Mermaid), `MdPreview`, `MarkdownView`, `Extensions`, `Gallery`, `look/ExtensionManifest`, `look/ExtensionIndex`, `look/Semver` |
| 11b | What the Settings page promises: a project's `.lotuspad/settings.json` read over the user's settings (only the settings kept per project: closing and the folder panel's options; a monoid of layers, the project's on top), followed on disk, the page noting a setting the project sets, and its Project button making and opening the file; New File (⌘N, the title bar's +) makes an untitled document, which ⌘S saves through Save As's bar (⇧⌘S for any text tab), ⌘W asks before losing, autosave leaves alone and quitting keeps; the terminal panel's shells start again in their folders at the next launch (the workspace file is version 3, versions 1 and 2 still read). A project's settings that run a program and the trust asked for them wait for settings that run one | `SettingsFile` (project), `Options`, `Pad` (`NewDoc`, `SaveAs*`), `HotExit`, `Workspace` (shells) |
| 7b | The palette lists Lotuspad's Editor-view commands in its order, with its titles, categories and keys (the parity test compares it): Reopen and Save with Encoding, Open in Terminal (the system's terminal in the file's folder), Open Settings File, Open Project Settings and its file, Open Default Settings, Open Keymap Settings, Select Theme, In Selection, Next and Previous Tab, Show Tab 1–9 and Show Last Tab, Focus Pane 1–9, Stage and Unstage All Changes, New Branch. Left for later: the bottom dock (Move Tab to Bottom Panel and back), terminals in the editor area (New Terminal in Editor Area, Move Terminal to Editor Area and back), Markdown Preview in the same pane (Show Usages, Problems, the References panel, calls, Show Signature, Format Selection, Language Servers and their settings file, and Copy Diagnostics came with step 15) | `PadCommands`, `Menus` (`OpenTerminal`) |
| 7c | Lotuspad's editor, tab, terminal and git commands, with its ids, titles, keys and palette order: Go to Line (a bar, and a press on the status bar's caret; a parity scene), Toggle Word Wrap, Toggle Minimap, Zoom In, Out and Reset (a picture's zoom when one is shown) and Toggle Line Blame as settings (`soft_wrap`, `minimap.show`, `buffer_font_size`, `git.inline_blame.enabled`), Copy and Trim, Use Tab's Theme for Syntax Colours; the editor's right-click menu and Open Context Menu at the Caret, a tab's right-click menu; Close Other, Left, Right, Saved and All Tabs, asking about each tab with edits in turn; the title bar's Editor Layout menu with Split Right and Down, Single Pane, Two and Three Columns and Two Rows; Clear Terminal, Close Panel, Show Outline (the sidebar's Outline page, which the activity bar's Outline button opens); Open Key Map and Open Default Key Bindings in tabs, Open Log on `studio.log`, which the container writes in Lotus Studio's folder, and whose path Copy Diagnostics names; Go to Next and Previous Change; a change shown inline from its gutter bar or the caret, Expand and Collapse All, Stage Change and Restore Change (at once, one undo takes it back); Copy Permalink to Line, View File History (a list over the editor, a commit's change in the diff dialog), Show Commit for Line; the Git page's right-click menus on a file, a folder and the row over every change; the diff dialog's Discard File and Discard hunk, asking first | `PadCommands`, `Menus` (`Text`, `Tab`, `Layout`, `GitFile`, `GitFolder`, `GitBulk`), `text/` (`GoToLine`, `CopyTrim`, `SelectedLines`), `Outline`, `UserKeys`, `Diagnostics`, `Hops`, `Hunks`, `FileGit`, `Blame`, `GitPanel` |
| 11c | The Settings page complete but for AI, Agent and Skills & MCP (step 17): every setting of Lotuspad's sections, with its key, words, group, control and default, kept in the same `settings.json` shape (a list as a JSON array), a project's file setting those Lotuspad keeps per project; fields with drafts set on Return, steppers, a menu for many choices (ADR 0129), font fields offering the fonts installed. Appearance: the themes (Follow system, the bundled looks, installed ones) with a preview each, Import VS Code theme, the extensions with Remove (asking first), Install Extension, Install from Folder and Open VSX's search with Install and Update; the UI font and size. Keymap: the key map file, Open Keymap File, Default Key Bindings and every command with its keys. In effect at once: the code font, weight and line height, every editor option (caret, highlighting, whitespace, guides, wrapping, gutter, scrolling, typing, wheel zoom, bracket colours), the indent of new files, closing brackets, line numbers, indent guides, Markdown lists; the terminal's scrollback, Option as Meta, OSC 52, font, cursor and contrast; the status bar's items; find's defaults, smart case, wrap and search as you type; blame's message, date, spacing and column, git off, tints and diff bars; the editor's toolbar; completions as typed, signatures, hover cards, the problems shown and at line ends. A parity scene per section, light and dark, until the page got Studio's own design (ADR 0129). Also in effect: the project panel's display options, tabs and preview tabs, max tabs, panes' opacity and border, the terminal's shell, folder, environment, venv, mouse, bell, selection, copy and panel options, auto fetch and its interval, blame delay, Stage and Restore buttons, run buttons (a play button on a program's entry point and each test, `Runnables`; a press works out the command from the build around the file and runs it in a terminal tab, kept as the last task), the outline's indent and guides, excluded files, ignored files in project search, search seeded from the caret, line endings of new files and enforced on save, the selection's highlight, opening Markdown with its preview (beside the editor, as Studio's preview is), the command history, the line indicator. A parity scene shows the run buttons. Inlay hints and semantic colours applied since ADR 0139 | `SettingsCatalog`, `EditorSettings`, `TerminalSettings`, `WorkbenchSettings`, `GitAiSettings` (Version Control), `Options`, `SettingsView`, `Settings` (themes, extensions, browse), `EditorLook`, `syntax/Rainbow`, `Workbench`, `Blame`, `Terminals`, `Code`, `Toolbar`, `Runnables`, `Changes` (auto fetch), `Hunks`, `text/Occurrences`, `Saves` |
| 12b | Title bar pickers: the project button opens the project picker (projects kept between launches, the open one checked, Open Folder…) or, in a Git checkout, the worktree picker (choosing one opens it); the branch button opens the branch picker (local branches, other worktrees, Create Branch…; a dirty tree asks before switching); a filter field, ↑ ↓, Enter, Escape; held by the `project-picker` and `branch-picker` parity regions | `TitlePickers`, `Projects` (the list kept), `PadView.folders`, `GitPanel.Ask` |
| 4b | The editor by syntax and the editor work of ADR 0116, 0117, 0120 and 0122: run buttons found from a scan that keeps its state every 32 lines, so a key reads the lines around it (`Runnables.Scan`); folding ranges asked of the server once the text rests and carried by lines between answers, Expand and Shrink Selection (⌃⇧⌘→ ⌃⇧⌘←, the runtime's keys) climbing the server's `selectionRange` chain, one request a climb, else the text's shape (`domain.lsp.Structure`, `StructureHandler`, `StructureFollows`); Tree-sitter for Java behind `tree_sitter` (Settings › Editor), off by default: colours by window over the lexer, folds once the text rests and Expand Selection's ranges where no server serves the file, each read a request done off the UI thread (`domain.syntax.Trees`, `TreesHandler`, `TreesFollow`, `infrastructure.syntax`); merge conflicts in the editor: sides tinted, Accept Current, Incoming, Both and Compare above each region, one undo per accept, Go to Next and Previous Conflict, accept at the caret, the count in the status bar (`merges`); the Search page's files to include and exclude, kept with the query in the workspace file, and `search.max_file_size`. Parity scenes `CONFLICTS`, `EXPAND_SELECTION` and `SEARCH_FILTERS`. Left for later: Expand and Shrink Selection in the palette and the Selection menu, which wait for the editor's own commands there (`ZedKeys` and commands that press keys) | `Runnables`, `Decor` (folds and selection ranges), `lsp/` (`foldingRange`, `selectionRange`), `Trees`, `Merges`, `StatusBar`, `PadCommands`, `ProjectSearch`, `Workspace`, `WorkbenchSettings` |

## Next, in order

| Step | What | From `lotus-pad` | From outside |
|---|---|---|---|
| 17 | The agent: sessions, composer, tool cards, approvals, review, setup, MCP. Restore on startup (`restore_on_startup`, Settings › General) already promises the session tabs: this step must keep them in the workspace file (a new version, the older ones still read) and bring them back with their drafts, as Lotuspad's `Workspace` does; until it lands, the setting brings back files, panes, panels and terminals only. The palette's agent commands come with it, in Lotuspad's places in `StudioCommands`: Stop, Run Command in Background, Close File Preview, Change Effort, Compact Conversation, Show What a Request Carries, New Session in a Worktree, Inline Assist, Add Problems to Agent Thread, Show Agent, Add to Agent Thread, Show Editor, Toggle Right Panel, Toggle Agent and Editor, Allow, Always Allow, Deny, Review Session Changes; and New (Session or File), which until then makes a file only. With them the Keymap section lists every command as Lotuspad does, and its parity scene compares the whole list again; the AI, Agent and Skills & MCP sections of Settings come with this step | `Harness*`, `agent/`, `Chat`, `Review`, `SetupView`, `Mcp*`, `Workspace` (sessions) | the agent's stream |
| 18 | Done (ADR 0144): Studio reads its command line; an app image, AppImage, Mac app and Windows installer from `lotus-studio/packaging`, with `lotus-agent`, AccessKit and an AOT cache; the release workflow builds `lotus-studio` and ships it as Lotuspad, every string the user sees saying Lotuspad; `lotus-pad` deprecated, kept while `lotus-parity` draws it | `packaging/` | |

### Step 17, landed so far (branch `studio/step-17-agent`, ADR 0111)

Sessions and drafts (`Agent`, its laws in `AgentLawsTest`); the panel beside the editor with the
transcript and composer, opened by the title bar's switch and the status bar's button; a run through
`RunAgent` on one `Agents` per folder and per model, its events fired into the `Inbox`; approval of
the calls a run waits for (`AnswerAgent`); the agent's own questions answered on a card, the picks
becoming the input the call runs with; replies read as Markdown, a fenced block copying on a press;
the composer showing the model and how hard it thinks, and readiness asked again whenever the
settings name another model; and the AI section of the Settings page (`ai.provider`, `ai.model`,
`ai.base_url`, `ai.effort`). And a folder's sessions come back at the next launch: one file each
under `~/.lotus-studio/sessions` in `lotus-agent`'s `SessionCodec` format, written whole through
`AtomicFile`; the workspace file is version 5 (the session ids in order, the one shown, each draft,
whether the agent's panel was open; versions 1–4 still read), so opening a folder lists its sessions
and reads each one (`ListSessions`, `LoadSession`), a transcript is written when a step ends and not
while text streams (`SaveSession`), closing a session forgets its file and what the engine
remembered (`DeleteSession`), and a request in a restored session runs with the conversation it had
(`Replay`). Shots: `studio-agent`, `studio-agent-empty`, `studio-agent-asking`,
`studio-agent-restored`.

In the palette the agent's commands sit where Lotuspad lists them: New Session, Send, Stop, Allow,
Deny, Show Agent, Show Editor, Toggle Agent and Editor, Close Session, Model and Thinking, Review
Session Changes.

The review of a session's changes (ADR 0112): the files the agent changed, as the session recorded
them and as git still lists them, each one's diff read from HEAD against the file on disk, the hunk
or line picked in it, a one-line comment kept there and carried by the commit under `Reviewed:`, the
files chosen for the commit and its message, and the commit itself, which asks git and the folder's
status again; a value in `domain.review` with its laws in `ReviewLawsTest`, drawn as a dialog over the
window with the files beside the diff, opened from the title bar and the agent panel. Shots:
`studio-review`, `studio-review-chosen`.

And Skills &amp; MCP (ADR [0113](../adr/0113-studio-skills-and-mcp.md)): the setup store read for the
open folder, every MCP server, plugin, skill, command and subagent with where it came from, and a
switch per target (Studio, Claude Code, Codex) for every project or for this one; adding, editing and
removing an MCP server through a dialog that masks secrets and keeps them in the system's store; an
import of what Claude Code and Codex have, with the items it would copy shown before it is applied
(`Importer.preview`); and Claude Code's MCP sign-ins in the open folder, asked with a short-lived
Claude Code and signed in through `mcp_authenticate` with a page in the browser; shots:
`studio-setup`, `studio-setup-project`, `studio-setup-add`, `studio-setup-remote`,
`studio-setup-remove`, `studio-setup-import`, `studio-setup-signin`.

The Agent view and its sidebar (ADR [0114](../adr/0114-agent-chat-look.md)): the title bar's Agent
side shows the folder's sessions in a sidebar of their own (New Session, each project with its
sessions and their ages, Show more) and the conversation across the content card, as Lotuspad's
Agent view does: a header with the folder, the session's title and a pencil that renames it, the
context count that opens the overview and a + menu; the column of at most 880 px and the composer of
912 px under it. Its right-hand panel is the session's overview (the session's facts and its newest
plan); each view keeps its own panel open or shut, so the Editor view comes back with the chat beside
the editor as it was left. Both right-hand panels, the overview and the chat beside the editor, resize
by dragging their left edge, each view keeping its own width (`domain.agent.Panels`, 200 to 1400 px,
400 at first) while the window is open, and a drag well below 200 px closes the panel. Parity scenes `AGENT_SIDEBAR` and `AGENT_VIEW`, light and dark. Shots:
`studio-agent-sidebar`, `studio-agent-sidebar-more`, `studio-agent-view`, `studio-agent-view-open`,
`studio-agent-view-overview`, `studio-agent-view-rename`, `studio-agent-view-dark`,
`studio-agent-view-editor`.

The providers and the AI and Agent sections (ADR [0128](../adr/0128-studio-agent-providers.md)):
every provider the AI section offers runs, Anthropic and OpenAI-compatible services through
AgentScope and Claude Code, Codex and OpenCode through their own programs (`infrastructure.agent.Backends`),
a session's answers, steers and stops going to the provider its turn ran on; under the section's
settings the chosen provider's state (`domain.ai.Access`), with a dialog, opened by Connect, to save a
service's key, and Forget for it (`KeyFile`, `~/.lotus-studio/agent.properties`, readable by you only, the environment's key
first, masked wherever it shows) or, for a command line, whether it is installed, Install and Sign in
in a terminal tab; the Agent section (`AgentSectionSettings`) read by the pure `Working` into the
mode a new session starts in and the engine's options (steps, instructions, plan reminders, commands
allowed without asking, when to sum up, the sandbox); neither section set by a project. Each run is
handed the setup store (Claude Code its flags, Codex its `CODEX_HOME`, the AgentScope agent the MCP
servers left on for Studio), a project's own agent files (`.claude`, `.mcp.json`, `.codex`) load only
once trusted through the same question as a project's `servers.json` (`domain.agent.ProjectFiles`),
and the AI section offers the provider's models as buttons. Shots: `studio-settings-ai`,
`studio-settings-agent`.

The agent's palette commands that the Studio has the work for (ADR 0128): Run Command in
Background (the command the session runs goes on in the background, `AgentPort.background`, on the
agent its turn ran on), Change Effort (the next effort the provider takes, `domain.agent.Efforts`),
Add Problems to Agent Thread, Add to Agent Thread (`@path:from-to` of the lines the selection
touches, ⇧⌘.), Always Allow (the calls allowed and a rule for each added to the commands allowed
without asking, `domain.agent.Allowing`) and Toggle Right Panel (⌥⌘B). An answer goes to the agent
the session's turn ran on, whatever the settings say by then. Questions with several answers were
built with the question card.

The session tabs and History (ADR [0124](../adr/0124-agent-view-navigation.md), which keeps them out
of the Agent view's title bar): the Editor view's agent panel shows the open sessions as tabs, with
New Session, History, Review and Chat or Overview beside them; closing a tab, a middle press on it or
Close Session in the palette puts the session away with its file kept (`AgentRules.putAway`), and
History lists the open sessions, then the kept ones by day (`domain.agent.History`). Shots:
`studio-agent-history`, `studio-agent-beside-overview`.

Compact Conversation (ADR 0128): the model sums the shown session up in the background, in a session
of its own on the provider the settings name (`AgentPort.summarize`), and the summary goes in once
the session is idle, after the items it sums up; the engine then forgets the conversation, so the
next request carries the summary and what followed it (`domain.agent.Compaction`, `SumUp`,
`ForgetMemory`).

Show What a Request Carries (ADR 0128): a dialog over the window lists what the backend the shown
session runs on loads in front of each request, by kind, with where each part comes from, when it
is sent and about how many tokens it is, and the whole against the model's window
(`domain.agent.Carried`, `ReadContext`, `ui.agent.CarriedView`). Shots: `studio-agent-context`,
`studio-agent-context-read`.

New Session in a Worktree (ADR 0124): a worktree beside the checkout on a new branch, opened with
a fresh session in it (`domain.agent.WorktreeSession`, `MakeWorktree`,
`infrastructure.git.WorktreeMaker`), from History and the palette.

Inline Assist (ADR 0128): ⌃↩ on the selected lines opens a bar over the editor; the model's lines
come back as a diff to accept with ⌘↩ as one edit Undo takes back, discard, or ask again
(`domain.inline`, `AskRewrite`, `ui.inline.InlineView`). Shots: `studio-inline-typing`,
`studio-inline-proposed`, `studio-inline-accepted`.

Claude Code's own `claude mcp login` in a terminal tab (ADR 0113): a browser sign-in that fails or
leaves the server waiting offers Sign in in a terminal, for a server Claude Code's own settings name
(`domain.setup.TerminalLogin`).

The model's review of the whole session (ADR 0112): Review with the model in the review panel writes
what it would fix, `path:line` each, above the diff, and Send to Agent puts it in the session's draft;
the sparkles beside Commit write the commit message (`ReviewPrompts`, `Assist`). Shot:
`studio-review-model`.

The rest of the overview (ADR 0124): sub-agents, background commands, the commands run, what the
setup hands the provider's runs, and the changes with Review, each section folding by its head
(`domain.agent.Overview`). Shot: `studio-agent-view-overview-full`.

The overview's Worktrees (ADR 0124): the checkouts of the repository the session works in, its own
first, each with its branch, where it is and the files changed there; a press opens another
(`domain.agent.SessionTrees`, git's list kept in `Pickers.checkouts`).

The bots (ADR 0076): the Bots menu in the Agent view's sidebar lists them and New Bot…; the dialog makes, edits and
deletes one, kept in `~/.lotus-studio/bots.txt` (`domain.bots`, `BotFile`). Shot: `studio-bot-dialog`. The overview's
Bots section turns a bot off for a session or gives it another model or effort there, kept in the workspace file
(version 7). Shot: `studio-agent-view-overview-bots`. The crew tools: an agent lists the bots, starts a session with
one in a tab of its own (on the bot's model, in a worktree of its own when the bot asks for one), reads where it is,
tells it more, and proposes a bot, or its deletion, in the bot's dialog for the user to answer (`CrewDesk`,
`CrewRules`). Shot: `studio-bot-dialog-proposed`.

Then: files beside the chat in the Agent view and Close File Preview (ADR 0140); the composer's model and effort
chips open their menus in place, the provider's models asked once and kept five minutes.

