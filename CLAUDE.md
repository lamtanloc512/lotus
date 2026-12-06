# lotus-ui

A declarative UI framework for Java 25: the UI is a pure function of state, drawn on the GPU, running on macOS, Windows and Linux.

## Mandatory rules

1. **Java 25**, no preview features.
2. **Use the skills before writing code.** Every new design starts with `paradigm-choice`, then load skills by task:

   | Task | Skill |
   |---|---|
   | New type, module or API | `paradigm-choice` (always, first) |
   | Views, handlers, keys, runtime, frame, animation, input, headless host | `ui-architecture` |
   | Class, record, factory, builder, public method | `java-api-design` |
   | Generics, enums, sealed hierarchies, switch over types | `java-types-generics` |
   | Exceptions, Result, concurrency, persistence | `java-errors-concurrency` |
   | ADTs, pure functions, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinators, laws, monoids, property tests | `fp-algebraic-design` |
   | Anything run per frame, per event or per streamed message: views, runtime, layout, caches, buffers | `performance` |

3. **Functional core, OOP shell.** `update`, `view`, `layout`, `diff` are pure functions. Native resources and the event loop are encapsulated objects.
4. **Every law has a property test** (jqwik). Core code does not merge without tests.
5. When reviewing, run the checklist at the end of each relevant skill.
6. **Bilingual docs.** `SKILL.md`, `CLAUDE.md`, `README.md` and `docs/**/*.md` are English (read by agents). Each has a Vietnamese reader copy beside it (`*.vi.md`). Change one, change the other in the same commit.
7. **Cost stays flat with the session's length.** A step, a frame or a streamed word must not cost more when the transcript or the tree is ten times longer. Load `performance` for any change on those paths and quote `LongBench` numbers before and after.
8. **Subagents get a model sized to the task.** Delegate only work with a clear brief (the files, the skills to load, the laws to keep, what to report). Pick the model by what the task needs:

   | Task | Model |
   |---|---|
   | Design, an ADR, a change across modules, a profile to read and decide on, a hard bug, reviewing a hot path | the largest model, or keep it in the main session |
   | A well-specified change in one to three files, tests for given laws, a `*.vi.md` copy from a finished English text, doc updates from a given diff | a mid-size model |
   | Finding where something is used, listing files, reading logs, running a benchmark or the tests and reporting the numbers | the smallest, fastest model (a read-only explore agent) |

   A subagent does not push to `main`. The main session reads its diff, runs the tests and commits.
9. **Few comments, on the abstraction.** Write Javadoc on types and on public or non-obvious methods: what it is, its laws, its contract. Leave method bodies without comments; a name, a type or a test says it instead. Comments, docs and research state what was decided, never where an idea came from or which product does the same; credit other projects only in the README's Inspiration section.

## Decisions

Each decision is an ADR in [`docs/adr/`](docs/adr/README.md): its date, its context and the decision in full. Read the ADR of an area before changing it. A new or changed decision is an ADR (both languages) with its line here, in the same commit; how to write one is in the index.

- [0001 Runtime model](docs/adr/0001-runtime-model.md): both handler styles (`Program.simple`, `Program.of`), our own flexbox in `lotus.core`, Skia behind `lotus.render`.
- [0002 Animation](docs/adr/0002-animation.md): `lotus.motion` springs; the runtime animates `transition`, `enter`/`exit` (ghosts) and `cycle` (spin, pulse, shimmer); every duration in `lotus.kit.Motion`.
- [0003 Design system](docs/adr/0003-design-system.md): views use `lotus.kit` tokens and components only; fonts belong to the theme.
- [0004 Controls](docs/adr/0004-controls.md): one pill shape; `Kit.Size` names a row of `Metrics`; one size, one height, radius and baseline.
- [0005 Rows shrink](docs/adr/0005-rows-shrink.md): `flex-shrink: 1`, never below min-content; `giveUp(n)` and `keepEnd()`.
- [0006 Text](docs/adr/0006-text.md): unhinted glyphs at sub-pixel positions; Skia paragraphs break lines, `SkiaText` draws them.
- [0007 Window chrome](docs/adr/0007-window-chrome.md): vector icons (`Icons`, Lucide), a drawn title bar, the macOS menu bar as data (`MacApp`).
- [0008 Agent harness](docs/adr/0008-agent-harness.md): AgentScope's `ReActAgent` with our tools in `lotus-agent`; a pure session model behind `AgentPort`.
- [0009 Sessions on disk](docs/adr/0009-sessions-on-disk.md): `SessionCodec`, replay, checkpoints and rewind, review, compaction, queue, plan, permissions, MCP, hooks, skills, subagents, inline assist, prediction, CLI and ACP, worktrees; the Codex and Claude Code backends. Stop takes priority over queued Codex events and ends approval pauses.
- [0010 Editors](docs/adr/0010-editors.md): `Indent` and `Syntax` data (pairs, brackets, comments), TextMate scopes, several selections (`Multi`), wrap and folds (`DisplayMap`, `Folds`).
- [0011 Editor menu](docs/adr/0011-editor-menu.md): Zed's four groups; items that cannot work stay disabled; keys from `PadCommands.keyLabel`.
- [0012 Command-click](docs/adr/0012-command-click.md): `Assist.Links` and `Interaction.Held`; `Code.click` decides a jump, the references or a popup.
- [0013 Minimap](docs/adr/0013-minimap.md): grab the band, or press to go to the line under the pointer, and drag past the strip; `MiniScale`.
- [0014 Pictures](docs/adr/0014-pictures.md): `Node.Picture` of an `Image` read from its header; decoded once by the renderer.
- [0015 Windows](docs/adr/0015-windows.md): JWM and Skia on the GPU in `lotus.desktop`; headless and windowed hosts share `Loop`.
- [0016 Scrolling](docs/adr/0016-scrolling.md): offsets are runtime state by `NodeId`; `END` follows new content; `scrollX` sideways (the folder panel).
- [0017 Keyboard](docs/adr/0017-keyboard.md): bindings as data on boxes, focus in the runtime, controlled text inputs.
- [0018 Git](docs/adr/0018-git.md): the git command line with porcelain v2 behind `GitPort`; gutter bars, tints, the Git page (list or tree, groups, history, sync), blame, review.
- [0019 Processes](docs/adr/0019-processes.md): ptys through the FFM API (`PtyProcesses`), `TermFeed` off the UI thread, `Node.Grid`, `Terminals`, `Tasks`. The task picker can start a task in a background terminal tab.
- [0020 Commands](docs/adr/0020-commands.md): `Command` data, a `Keymap` the user's `~/.lotuspad/keymap` overlays, one `CommandRegistry`, the palette.
- [0021 Looks](docs/adr/0021-looks.md): VS Code's Light and Dark Modern by default; `VsTheme` maps any VS Code theme onto the tokens; views name no colour.
- [0022 Pointer shapes](docs/adr/0022-pointer-shapes.md): `lotus.api.Cursor` through `Style.cursor`; `Cursors.at`; `SetCursor` only when it changes.
- [0023 Library sources](docs/adr/0023-library-sources.md): definitions outside the project open as read-only copies in `~/.lotuspad/sources` (`Library`, jdtls `classFileContents`); a server that cannot read a copy's place is sent the copy as a file (`Library.askedAs`).
- [0024 Hover and press](docs/adr/0024-hover-and-press.md): `Kit.hover()` and `pressed()` veils; every pressable hovers (`HoverLawTest`).
- [0025 Buttons](docs/adr/0025-buttons.md): flat buttons: PRIMARY, SECONDARY (tonal), OUTLINE, GHOST; Settings rows and the save bar.
- [0026 Links with the command key](docs/adr/0026-links-with-the-command-key.md): the lexer picks names, the server confirms a definition (`Code.Answers`) before an underline shows.
- [0027 Panel widths](docs/adr/0027-panel-widths.md): the content keeps `CONTENT_BASIS`; side panels are fixed widths with `shrinkTo`; splitters drag 1:1.
- [0028 Language servers](docs/adr/0028-language-servers.md): found on `PATH` or managed in `~/.lotuspad/servers` (`ManagedServers`, `ServerSources`, `Archive`); `servers.json`.
- [0029 Agent chat](docs/adr/0029-agent-chat.md): `Style.selectable`, Markdown replies, what folds (`Chat`), one searchable model menu (`ModelMenu`), the right panel's sections, a composer that wraps, commands to the background.
- [0030 Agent files](docs/adr/0030-agent-files.md): the right panel holds the session's changes; every way to a file the agent made opens it.
- [0031 Context usage](docs/adr/0031-context-usage.md): `AgentEvent.Usage` as each backend reports it, never made up; `ContextUse`; the effort chip; account limits (`AgentEvent.Limits`, `RateLimits`) and cost (`AgentEvent.Spent`, session format 8) in the composer (`Spending`).
- [0032 Gutter and hover](docs/adr/0032-gutter-and-hover.md): diff bars, numbers, a fold column; the hover tint after 300 ms; answers cached per text.
- [0033 Sub-agents](docs/adr/0033-sub-agents.md): `AgentEvent.SubAgent` and `Within`, a nested `Session.SubAgent`; Codex threads, Claude Code's Task; `SubAgentsView`.
- [0034 Steering](docs/adr/0034-steering.md): Enter on a busy session waits above the composer and steers when the agent runs a command, ⌘↩ queues, both editable; `Session.Steer`; how each backend takes it.
- [0035 Keys](docs/adr/0035-keys.md): Zed's shortcuts per platform (`ZedKeys`), sequences (`Chords`), contexts as boxes.
- [0036 Context menus](docs/adr/0036-context-menus.md): `Anchor.placement`: at the pointer as macOS does, flipped only when it must.
- [0037 Agent file viewer](docs/adr/0037-agent-file-viewer.md): Agent files open in right-panel tabs, and diff hunks link into Review changes with a session feedback queue.
- [0038 References](docs/adr/0038-references.md): a results tab of excerpts (`References`, `ReferencesView`), peeked beside; a popup for a short choice.
- [0039 Stability](docs/adr/0039-stability.md): a `Fault` per phase, the last good tree stays; `Report` and `Watchdog`; language server and backend time limits; heavy cases bounded.
- [0040 Agent cost](docs/adr/0040-agent-cost.md): `TokenBench`, provider caching (`Caching`), plain-text tools, instructions and outputs cut.
- [0041 Compaction and context](docs/adr/0041-compaction-and-context.md): a background summary at the model's share (`Compaction`, `CompactAt`); what a request carries (`Context`).
- [0042 Middle button](docs/adr/0042-middle-button.md): `onMiddlePress`; every tab closes with it.
- [0043 Folder panel and editor panes](docs/adr/0043-folder-panel-and-editor-panes.md): Zed's row picking (`Picked`, `onPressHeld`), asking the agent about rows, the Editor view's panes, drag to split (`Panes.Zone`).
- [0044 Closing and selections](docs/adr/0044-closing-and-selections.md): closing an edited tab asks (`Unsaved.Ask`); a selection marks its other occurrences (`Occurrences`).
- [0045 Markdown preview and Mermaid](docs/adr/0045-markdown-preview-and-mermaid.md): `Pad.Preview` tab drawn by `MarkdownView`; Mermaid flowcharts, sequence, class and state diagrams, Gantt and pie charts as `Node.Drawing`, groups laid out as compound graphs.
- [0046 Workspace restore](docs/adr/0046-workspace-restore.md): a `Workspace` value per folder: tabs, panes, carets, scroll, folds, sessions, terminals, and the project following the selected session. Supports `--fresh`.
- [0047 History menu](docs/adr/0047-history-menu.md): sessions by day (`SessionList`); a file that cannot be read is a quiet row.
- [0048 Status bar](docs/adr/0048-status-bar.md): Zed's quiet line (`StatusBar`): the Projects toggle, problems, server activity, caret; give-up ranks.
- [0049 Inline diff hunks](docs/adr/0049-inline-diff-hunks.md): `InlineBlock` rows in the editor; a gutter bar opens its change (`Hunks`): stage, restore.
- [0050 Activity bar](docs/adr/0050-activity-bar.md): the Editor view's column of sidebar pages (`ActivityBar`); every new page gets its icon there.
- [0051 Startup](docs/adr/0051-startup.md): `Startup` marks (`-Dlotus.startup=report|exit`) time a launch; every package ships an AOT cache made by one launch (`train-aot.sh`); the kept `PATH` at once, fonts warmed on a thread; no build-time generation for now.
- [0052 On HarnessAgent](docs/adr/0052-harness-agent.md): `HarnessAgent` around the `ReActAgent`: the conversation kept on disk (`Memories`), large results to files, a guard against a full window (`WindowGuard`).
- [0053 Outline](docs/adr/0053-outline.md): a sidebar page of the shown file's symbols as a tree (`Outline`): the caret's symbol lit, a press goes there, folds; ⇧⌘B.
- [0054 Problems tab](docs/adr/0054-problems-tab.md): the problems as a results tab like Zed's project diagnostics (`Problems`): titled by the counts, messages under their lines, filterable by severity and text, following the servers.
- [0055 Pasting files and pictures into the chat](docs/adr/0055-paste-into-chat.md): the composer's paste key takes copied files and pictures (`Editor.onPasteFiles`, `lotus.desktop.Pasteboard`), mentioned so pictures go as images.
- [0056 Attachments in the composer](docs/adr/0056-composer-attachments.md): a draft's `@file` mentions as chips above its text (`Mentions`, `HarnessView.attached`). A picture shows its thumbnail and keeps its path in the request sent to the agent. A press opens the file and the X removes it.
- [0057 Diff tabs](docs/adr/0057-diff-tabs.md): a larger diff dialog with **Open in New Tab** (`GitPanel.OpenInTab` opens a read-only `Pad.Diff`), and no **Open in Editor** in the editor view.
- [0058 Settings](docs/adr/0058-settings.md): settings as data (`Setting`, `SettingsCatalog`, `Options`) on Zed's pages with a search; `settings.json` with Zed's keys, a project's over the user's.
- [0059 Incremental frames](docs/adr/0059-incremental-frames.md): the same node instance is the same layout (`Layout.measure` with the last `Measured`, `LayoutReuseLawsTest`); views memoize unchanged parts on what they read (`HarnessView.PARTS`); a frame with no new state draws nothing; `Index`, one walk per laid-out tree.
- [0060 Sessions saved by blocks](docs/adr/0060-sessions-saved-by-blocks.md): format 6 writes each text once and a file's later versions as line edits (`TextDelta`); a session is written whole once per run, then a block of what changed per save (`SessionCodec.append`, `SessionFiles`); a block cut short is passed over; the last line names the title and counts.
- [0061 Windowed transcript](docs/adr/0061-windowed-transcript.md): `Style.windowed` measures every keyed child of a column in a scrolling box but places only those near the view (`Windows`, `Measured.windows`); `Loop.window` lays the tree out again without the view when scrolling passes them; `Stage` lets no returning child enter or leave.
- [0062 Inlays and paints](docs/adr/0062-inlays-and-paints.md): `Inlay` text inside a line that holds no index (the caret steps over it, wrap counts it) and `Paints` laid over the highlighter (`Runs`); Lotuspad's `Decor` asks servers for inlay hints and semantic tokens once the text rests, carries them through edits, and maps token types to TextMate scopes.
- [0063 Editor toolbar](docs/adr/0063-editor-toolbar.md): breadcrumbs (the path, then the caret's symbols, `Outline.path`) and quick actions above each editor (`Toolbar`): Find, Inline Assist, the Selection menu of registered commands (`Menus.registered`), Editor Controls as settings; `toolbar.*`.
- [0064 Zoomable pictures](docs/adr/0064-zoomable-pictures.md): a picture opens fitted; a bar steps its scale (`Pictures.STEPS`), Fit and 100%, a double press between them; the zoom keys act on a picture tab; a pinch or the ⌘ wheel zooms smoothly (`Box.onZoom`, `Pinch`, `Pinches`); the scale kept by path (`Workspace.Live.zooms`), shared by the picture tab and the agent's file viewer.
- [0065 Run buttons](docs/adr/0065-run-buttons.md): `GutterButton` over a line's number, so text never moves; `Runnables` finds mains and tests (Java, Kotlin, Python, Go, Rust, JS/TS) and plans the command from the build around the file (Maven, Gradle, Cargo, go, pytest, Vitest/Jest); it runs in a terminal tab as the last task; `gutter.runnables`.
- [0066 Extensions and colour themes](docs/adr/0066-extensions-and-themes.md): VS Code `package.json` and `lotus-extension.json` manifests (`ExtensionManifest`); installed in `~/.lotuspad/extensions` (`Extensions.Folder`, `extensions.json`) from a `.vsix`, `.lotusext` or folder; colour themes only, icon themes left out; Open VSX search, details and checked installs (`Gallery`); Select Color Theme ⌘K ⌘T with a live preview (`ThemePicker`).
- [0067 Agent plugins](docs/adr/0067-agent-plugins.md): plugins and marketplaces in the shape other agents share (`Plugins`), kept in `~/.lotuspad/plugins` (`PluginStore`, `PluginIndex`, `PluginStore.add` for `owner/repo`, a git address or a folder); the right panel's Customize section (`AgentSetup`) lists and switches them, and its + menu adds an MCP server to `mcp.json` (`McpServers.put`, `Json.render`), a skill, command or subagent from a template (`NewParts`), or a plugin.
- [0068 A backend's own conversation](docs/adr/0068-backend-conversations.md): a session keeps the id the backend that runs it knows the conversation by (`Session.Backend`, reported by `AgentEvent.Backend`) and resumes it after a launch instead of being told the conversation again (`Outgoing`, `Outgoing.resumes`); a conversation the backend lost, or a session another backend ran last, is told the replay; format 7 writes it, and a Task's result is the sub-agent's report (`Session.REPORT`).
- [0069 Our own JWM](docs/adr/0069-our-own-jwm.md): JWM 0.4.25's Java and native sources in `lotus-jwm` (module `lotus.jwm`); the macOS library built from `native/` on every Mac build (`native/build-macos.sh`, Xcode's command line tools), Windows and Linux libraries unpacked from the published jar.
- [0070 A render thread on macOS](docs/adr/0070-render-thread.md): the UI thread records each frame as a `Picture`; the `lotus-render` thread replays it into a drawable and presents it, newest first (`Presenter`, laws in `PresenterLawsTest`; `MetalLayer`, the GPU context under one lock); a frame while the user changes the window's size (`isInLiveResize`) is drawn on the UI thread with the window's transaction, every other one on the render thread; for 1 s after input every refresh presents a frame, the last picture again when nothing changed (`Host.KEEP_ALIVE`, `MetalLayer.repeat`, ProMotion stays at full rate); JWM's display link stops after 30 idle ticks and a frame asked for at rest is sent at once; `-Dlotus.renderThread=false` draws on the UI thread.
- [0071 Generational ZGC](docs/adr/0071-generational-zgc.md): every packaged Lotuspad runs `-XX:+UseZGC -Xmx4g -XX:SoftMaxHeapSize=768m -XX:ZUncommitDelay=30` (macOS launcher, jpackage `--java-options`; the heap stays near what is live), and `train-aot.sh` makes its AOT cache with the same collector, since JDK 25 refuses a cache made with another.
- [0072 Drawing that does not wait for the program](docs/adr/0072-compositor.md): scroll as a translation (`Offsets`), boxes placed relative to their parent, a `Scene` of retained parts that `Compose.draw` draws at a time; on macOS the render thread composes while anything moves. A model thread is left out unless input still waits.
- [0073 Accessibility](docs/adr/0073-accessibility.md): roles, names and states as data (`Access`, `Role`, inferred when unset), a pure `AccessTree` per placed frame reused by identity (`Headless.access()`, its `dump`), reader actions as `Interaction.Read` that send what a press or key sends, `Cmd.announce`, all built (step 1); the kit's and Lotuspad's roles (switch, radio, tab, menu, one dialog named by its heading, tree, tab list), every control named (`NamedLawTest`), `Role.NONE` for a scrim (step 2); the macOS bridge: AccessKit C 0.23.2 built from its tag (`build-accesskit.sh`), `AccessUpdate` (physical pixels, a scroll is one node), `AccessKit` through FFM, an `AccessBridge` per window that builds nothing until VoiceOver listens and turns its requests into `Interaction.Read` (step 3); text for readers: `AccessText` runs of whole characters for fields, an editor's visible rows and a terminal's screen, run ids kept by box and start, `TEXT_RUN` children with their selection, `SET_TEXT_SELECTION` and `REPLACE_SELECTED_TEXT` as `Interaction.Read.Select` and `Replace` (step 4); steps 3 and 4 not yet checked on a Mac; to come: Windows and Linux.
- [0074 Letting a backend's sandbox write .git](docs/adr/0074-sandbox-writes.md): a failed command naming `.git` (`SandboxWrites.deniedGit`) asks in the conversation; Allow adds it to Codex's `writable_roots` or Claude Code's `sandbox.filesystem.allowWrite` (`AgentPort.allowGitWrites`) and retries; app-server turns carry the roots.
- [0075 Generative UI](docs/adr/0075-generative-ui.md): a reply's ```` ```a2ui ```` block (A2UI v0.9) drawn in the chat by `lotus.a2ui` (`Surface`, `SurfaceView`, `Charts`: Table, Chart, Stat beside the basic catalog); a block continues earlier surfaces and draws while written; checks, functions, pictures; inputs per block, kept in `forms.json` (`Chat.forms`); a button's action is the next request (`GenUi.request`); `UiBlocks` tells every backend unless `agent.generative_ui` is off.
- [0076 Bots, and sessions an agent starts](docs/adr/0076-bots-and-spawned-sessions.md): the user's bots (`Bots`, `~/.lotuspad/bots.txt`: provider, model, effort, mode, instructions, worktree) in a panel under Projects, each session turning bots off or giving one another model; `list_bots`, `spawn_session`, `session_status`, `message_session` (`lotus.agent.Crew`) as the own agent's tools and over a loopback MCP server for Claude Code and Codex (`CrewServer`); the window answers (`Crews`, `CrewDesk`), a spawned session in a tab of its own.

## Modules

| Module | Role | Paradigm | Status |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (a picture's bytes, format and size, read from its header), `Cells` (what a `Node.Grid` shows), `Offstage` and `Cycle` (how a box enters, leaves and moves by itself), `Cursor` (the mouse pointer's shape over a box), `Viewport` (the line at an editor's top and its closed folds), `Drawing` (a vector drawing of paths and one-line labels, shown by `Node.Drawing` at its size, scaled down as a whole to the width it gets), `Inlay` and `Paints` (text an editor draws inside a line, styles laid over its ranges): public types | FP | built |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (exact position and velocity, retarget keeps both) | FP | built |
| `lotus.process` | Processes on pseudo-terminals or pipes: `ProcessPort` (run, write, resize, stop, the registry of running processes), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail`; `PipeProcesses`, the port on pipes, which the agent's background commands run on; `PtyProcesses`, pseudo-terminals on macOS and Linux; `Processes`, the two as one | FP values + OOP port | built (ConPTY planned) |
| `lotus.core` | Flexbox layout, hit test, tree dump, the shared `Loop` (Model-Update-View, commands inline or on virtual threads), the `Interaction` machine (pointer, focus, key bindings, text editing with IME composition, scrolling, motion with `Stage`: boxes entering, ghosts leaving, cycles), headless host, and in `lotus.core.vt` the terminal's pure VT parser and screen (`VtParser`, `Screen`, `Terminal`; bytes in, an immutable screen out; the package doc lists the supported sequences), `TermCells` and `TermKeys`, and `Grids`, which sizes a `Node.Grid`, and the accessibility tree (`AccessTree`, `Interaction.Read`, ADR 0073) (built); keyed diff (planned) | FP core + OOP runtime | partly built |
| `lotus.kit` | Auvyx design system and the looks: `Theme` tokens, `Type` scale, `Kit` components, bundled fonts (OFL, see `lotus-kit/NOTICE`), `SyntaxTheme` (TextMate and VS Code themes), `Look`, `VsTheme` and `Colors` (VS Code themes as looks, contrast), `Motion` (the kit's springs, distances and periods) | FP | built |
| `lotus.a2ui` (`lotus-a2ui`) | A2UI v0.9 surfaces as values and views: `Surface` (messages folded into one surface), `Data` (the model by JSON pointer), `Functions` (the calls a prop may make: formats, checks, logic), `SurfaceView` (drawn with `lotus.kit`), `Charts` (bar, line and pie as a `Drawing`), `Signal` (what the user does); requires only `lotus.kit` | FP | built |
| `lotus.render` | Skia (Skija 0.143.18): text measuring, painting (pictures decoded once and cached, `PictureCache`), PNG snapshots | OOP, local mutation | built |
| `lotus.jwm` (`lotus-jwm`) | JWM 0.4.25 kept here: windows, input, the display link and the GPU layers; the macOS library built from `native/` (ADR 0069) | upstream's OOP | built |
| `lotus.desktop` | Real windows: JWM (`lotus.jwm`) for windows and input, Skia on the GPU (on macOS a render thread replays each recorded frame, ADR 0070); `Desktop.run(program, options, text)`; on macOS VoiceOver through AccessKit (`AccessKit`, `AccessUpdate`, `AccessBridge`, ADR 0073) | OOP shell | built (mouse, keyboard, clipboard, IME, the macOS screen reader bridge) |
| `lotus.examples` | Sample apps (counter, agent panel), `Gallery`, which renders them to PNG, and `DesktopDemo`, which opens them in a window | FP views | built |
| `lotus.git` (`lotus-git`) | Git as values: `Git` (status, tree tints, branches, worktrees, blame, and the arguments each parser reads), `Patch` (one file's hunks: parse, render for `git apply`, apply, build from a line diff), `Gutter` (diff marks that follow edits), and the `GitPort` interface; `GitCli`, the engine that runs the git command line (reads, and writes one at a time per repository); `Permalink` (a link to lines of a file on GitHub, GitLab or Bitbucket from a remote's address, a commit, a path and lines), reads of a repository's remotes and of a file's history (`Git.remotes`, `Git.history`, bounded to 100 commits); a spike test runs the real git | FP core + port interface + OOP engine | built |
| `lotus.agent` (`lotus-agent`) | Coding agent: pure session model (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) and the AgentScope bridge (`lotus.agent.scope.Agents` on `HarnessAgent`: `Harness`, `Memories`, `WindowGuard`; `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` for an Anthropic Console account through `ant auth`; `Services`, the named OpenAI-compatible services, and `Catalog`, a service's list of models read purely and fetched over HTTPS; keys are kept per host in `AgentSettings.keys`, law: going to another service and back gives the key back), and OpenAI's Codex command line as a second backend (`lotus.agent.codex`: pure `CodexEvents` and `AppServerEvents`, the `Codex` runner and `CodexServer`, which stops to ask; its sign-in and models are asked of a short-lived `codex app-server`, `account/read` and `model/list`, and shown in Settings), and Anthropic's Claude Code command line as a third (`lotus.agent.claude`: pure `ClaudeEvents` and `Control`, the `ClaudeCode` runner, one stream-json process per session that stops to ask) | FP core + OOP bridge | built |
| `lotus.pad` | Lotuspad, an agent harness (sessions, tool cards, approvals, diffs in dialogs) and a Notepad++-style editor: its own title bar with tab pills and a menu bar on macOS, reopens the last folder (⌘O for another), folder panel with icons that follows the disk (`FolderWatcher`), preview tabs (italic until a double click or an edit), right-click menus (`Menus`), a resizable sidebar and right panel that close when dragged too narrow, a Claude-style composer (multi-line, lists, + menu, mode, model and effort, context ring), session tabs with a History menu, a projects panel (git branch and worktrees, `Projects`), and a right-hand panel (context, changes, or the conversation beside code), notifications (`Toasts`), workbench font settings, language servers through LSP4J (`LspClients`, set up per language by `~/.lotuspad/servers.json` and the project's `.lotuspad/servers.json`, read field by field on top: command, off, settings, initialization options (`ServerConfig`, laws: render then parse gives it back, merging is a monoid); a file no installed server serves is served by a server Lotuspad fetches itself when its language is Java, Scala or Kotlin (`Servers`, `ManagedServers`, the Language servers page in Settings), else says so once with an Install button that runs the platform's install line in a terminal tab (or, for rust-analyzer and clangd, fetches it), and a command that ends well opens such files again; Restart Language Servers and saving a `servers.json` start them anew; pure `Lsp` and `Code`: problems, completion, hover (a card that stays while the pointer is on its word or on it, scrolls, shows Markdown through the pure `Markdown` reader and opens its links: `file:` at a line through Go to Definition's path, `http(s):` in the browser), definition, declaration, implementation, type definition, incoming and outgoing calls (one level) and references (as a results tab of excerpts grouped by file, `References`, `ReferencesView`; a short choice of definitions is a popup at the caret), signature help, document highlight, rename with prepare, code actions and quick fixes, symbols in a file (⇧⌘O) and in the project (⌘T) as `Symbols` pickers, format and format selection (`textDocument/rangeFormatting`, the touched lines), ⌘-click (Ctrl-click on Windows and Linux) on a name as Go to Definition with the name underlined while the key is held; back and forward; edits that change several files are a pure `Lsp.WorkspaceEdit`, applied in memory to open documents and byte for byte on disk to the rest, where the protocol's line counting ignores a byte order mark; a server's own edit is refused when it names an older version than the one last sent), a minimap, diff bars in the gutter and status tints in the folder panel (`Changes`), a Git page in the sidebar that lists changes as a list or a tree (`GitTree`), grouped, stages files and hunks, commits, switches branches, fetches, pulls, pushes or publishes, and shows the history with each commit's files (`GitPanel`), an activity bar of the sidebar's pages in the Editor view (`ActivityBar`), the caret line's blame after its text, its commit and Compare with HEAD (`Blame`), a review of a whole session with line comments for the agent, a commit of its files and a pull request (`Review`), tabs that hold text, a picture or a file it cannot show (`Pad.Tab`: `Doc`, `Picture`, `Other`, told apart by `Disk.read` from the file's bytes; text commands take a `Doc`), ⌘P, find and replace, syntax colours with imported TextMate themes, colour themes from extensions installed from a `.vsix`, a `.lotusext`, a folder or Open VSX (`Extensions`, `Gallery`) and Select Color Theme with a live preview (`ThemePicker`, ⌘K ⌘T), smart indent and guides, status bar, a command palette (⇧⌘P), a terminal panel with tabs (`Terminals`) and a task runner (`Tasks`), find and replace across the project in the sidebar's Search page (`ProjectSearch`, ⇧⌘F; Replace All through `Code.applyEdit`), saving that formats, trims and ends with a line break as Settings or the file's `.editorconfig` say (`Saves`, `EditorConfig`, `SaveFixes`), autosave and hot exit (`HotExit`: unsaved files kept at quit and opened again at the next launch), split panes (`Panes`: a tree of panes over the one tab list, kept in line by `Panes.sync`; Split Right ⌘\\, a tab strip per pane, a divider that drags, tabs dragged to reorder or to another pane), encodings (`Disk.decode`: UTF-16 by its mark, UTF-8, else Windows 1252; a file is saved in the charset it was read in, `Disk.encode` naming a character it cannot hold; Reopen or Save with Encoding from the status bar, `Encodings`), safe ⌘Q, and workspace restore (`Workspace`: the session tabs, the editor's tabs with carets, scroll, folds and split panes, the panels and the terminals' folders, kept per folder and brought back at launch unless `--fresh` or the setting says not to) (`lotus.pad.Lotuspad [folder] [--dark] [--syntax theme] [--fresh]`) | FP views, disk work as `Cmd` | built |
| `lotus.platform` | What JWM lacks: accessibility (ADR 0073: the tree is built in `lotus.core`; the bridge, AccessKit in `lotus.desktop`, is built for macOS, Windows and Linux to come) | OOP | planned |

`lotus.api`, `lotus.motion`, `lotus.process` and `lotus.core` may only `requires java.base` (and each other); `lotus.api` reads `lotus.motion` for `Spring`.

## Build

Maven 3.9 with a JDK 25 on `JAVA_HOME`. The `lotus-ui` cloud environment's setup script installs Temurin 25 at `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

On macOS the build compiles `lotus-jwm`'s native library (ADR 0069), which needs Xcode's command line tools (`xcode-select --install`). On Linux, Skia needs `libEGL.so.1` (`apt-get install -y libegl1`), and the text tests in `lotus.render` measure installed fonts: `fonts-inter fonts-jetbrains-mono fonts-dejavu-core fonts-dejavu-mono fonts-liberation fonts-noto-color-emoji` (the CI installs them). Render the examples to PNG after `mvn -q install -DskipTests`:

```bash
mvn -q -pl lotus-examples dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-examples/target/classes:$(cat lotus-examples/target/cp.txt)" lotus.examples.Gallery target/gallery
```

Open an example in a real window (JWM; Metal on macOS, Direct3D 12 on Windows, OpenGL on Linux; `-Dlotus.backend=metal|direct3d|opengl|raster` overrides it, though raster crashed under Xvfb). Arguments: `counter` or nothing for the agent panel, plus `--dark` and `--auvyx-fonts`; `-Dlotus.reduceMotion=true` turns animation off:

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-examples/target/classes:$(cat lotus-examples/target/cp.txt)" lotus.examples.DesktopDemo counter
```

With no display (a cloud container), run it under Xvfb: `xvfb-run -a -s "-screen 0 1280x800x24"`, click with `xdotool mousemove X Y click 1` (window at 0,0, coordinates from the tree dump) and screenshot with `import -window root`. The window needs `libgl1 libglx-mesa0 libgl1-mesa-dri libopengl0` on Linux; Xvfb, xdotool and ImageMagick are only for this check.

Build `Lotuspad.app` for macOS (its own Temurin 25 runtime and icon; unsigned) after `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (or `x64`). Every package launches the finished app once to make its AOT cache (`lotus-pad/packaging/train-aot.sh`, a display needed, `xvfb-run` on Linux; the Mac app only on a Mac of its CPU; `NO_AOT=1` skips it), and its launcher reads it with `-XX:AOTCache`. With Rust installed, `build-app.sh` also builds AccessKit's library for the screen reader bridge (`lotus-desktop/native/build-accesskit.sh`, ADR 0073); without it the app has no VoiceOver support. Tests of the bridge run against the library named by `LOTUS_ACCESSKIT` and skip without one.
Linux and Windows builds come from one jpackage app image (`lotus-pad/packaging/app-image.sh`: launchers `Lotuspad` and `lotus-agent`, jpackage's runtime with `bin/java` kept for the managed language servers): `lotus-pad/packaging/linux/build-appimage.sh target/dist` makes the AppImage (`AppRun` starts Lotuspad, or the agent for `agent …` or a link named `lotus-agent`; without `appimagetool` it leaves the AppDir), `lotus-pad/packaging/windows/build-windows.sh target/dist` the Windows zip (Git Bash). jpackage builds only for its own machine, so `.github/workflows/release.yml` builds each on its own runner and publishes them for a `v*` tag; `.github/workflows/ci.yml` runs `mvn verify`. Without `--dark` or `--light`, Lotuspad reads the desktop's appearance at launch (`Appearance`: `defaults`, `reg query`, `gsettings`).

Run Lotuspad on a folder (build first; on macOS JWM may need `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Look at the PNGs before calling a UI change done.

Each Maven module is a JPMS module (`src/main/java/module-info.java`). Tests use JUnit 5, jqwik and AssertJ and run on the class path. Lotuspad's tests hold macOS's conventions on every machine (`-Dlotus.platform=mac` in `lotus-pad/pom.xml`; `Platform.current()` reads `lotus.platform` before `os.name`): they drive a headless window as a Mac, so the key map must be the Mac's too. A test about another platform's keys passes that platform explicitly.

## Working with the repo

Before each task: `git fetch origin main` and work on the newest code. Before pushing, fetch again; if main moved, rebase.
