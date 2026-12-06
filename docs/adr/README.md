# Architecture decision records

> Vietnamese reader copy: [README.vi.md](README.vi.md). Keep both in sync in the same commit.

An ADR is one decision: its date, its status, what led to it and the decision itself, in full. A new decision is
a new ADR with the next number; a decision that changes an earlier one is a new ADR whose context names the ADR it
replaces, and the older one's status becomes `Superseded by NNNN`. Small additions to a decision (a law, a test, a
measurement) go into its ADR. Write each in English with its Vietnamese copy beside it (`NNNN-name.vi.md`), and add its
line to this index and to the Decisions list in `CLAUDE.md`, all in the same commit.

| ADR | Decision | Date | In short |
|---|---|---|---|
| [0001](0001-runtime-model.md) | Runtime model | 2026-12-02 | both handler styles (`Program.simple`, `Program.of`), our own flexbox in `lotus.core`, Skia behind `lotus.render` |
| [0002](0002-animation.md) | Animation | 2026-12-02 | `lotus.motion` springs; the runtime animates `transition`, `enter`/`exit` (ghosts) and `cycle` (spin, pulse, shimmer); every duration in `lotus.kit.Motion` |
| [0003](0003-design-system.md) | Design system | 2026-12-02 | views use `lotus.kit` tokens and components only; fonts belong to the theme |
| [0004](0004-controls.md) | Controls | 2026-12-02 | one pill shape; `Kit.Size` names a row of `Metrics`; one size, one height, radius and baseline |
| [0005](0005-rows-shrink.md) | Rows shrink | 2026-12-02 | `flex-shrink: 1`, never below min-content; `giveUp(n)` and `keepEnd()` |
| [0006](0006-text.md) | Text | 2026-12-02 | unhinted glyphs at sub-pixel positions; Skia paragraphs break lines, `SkiaText` draws them |
| [0007](0007-window-chrome.md) | Window chrome | 2026-12-02 | vector icons (`Icons`, Lucide), a drawn title bar, the macOS menu bar as data (`MacApp`) |
| [0008](0008-agent-harness.md) | Agent harness | 2026-12-02 | AgentScope's `ReActAgent` with our tools in `lotus-agent`; a pure session model behind `AgentPort` |
| [0009](0009-sessions-on-disk.md) | Sessions on disk | 2026-12-02 | `SessionCodec`, replay, checkpoints and rewind, review, compaction, queue, plan, permissions, MCP, hooks, skills, subagents, inline assist, prediction, CLI and ACP, worktrees; the Codex and Claude Code backends |
| [0010](0010-editors.md) | Editors | 2026-12-02 | `Indent` and `Syntax` data (pairs, brackets, comments), TextMate scopes, several selections (`Multi`), wrap and folds (`DisplayMap`, `Folds`) |
| [0011](0011-editor-menu.md) | Editor menu | 2026-12-02 | Zed's four groups; items that cannot work stay disabled; keys from `PadCommands.keyLabel` |
| [0012](0012-command-click.md) | Command-click | 2026-12-02 | `Assist.Links` and `Interaction.Held`; `Code.click` decides a jump, the references or a popup |
| [0013](0013-minimap.md) | Minimap | 2026-12-02 | grab the band, or press to go to the line under the pointer, and drag past the strip; `MiniScale` |
| [0014](0014-pictures.md) | Pictures | 2026-12-02 | `Node.Picture` of an `Image` read from its header; decoded once by the renderer |
| [0015](0015-windows.md) | Windows | 2026-12-02 | JWM and Skia on the GPU in `lotus.desktop`; headless and windowed hosts share `Loop` |
| [0016](0016-scrolling.md) | Scrolling | 2026-12-02 | offsets are runtime state by `NodeId`; `END` follows new content |
| [0017](0017-keyboard.md) | Keyboard | 2026-12-02 | bindings as data on boxes, focus in the runtime, controlled text inputs |
| [0018](0018-git.md) | Git | 2026-12-02 | the git command line with porcelain v2 behind `GitPort`; gutter bars, tints, the Git page, blame, review |
| [0019](0019-processes.md) | Processes | 2026-12-02 | ptys through the FFM API (`PtyProcesses`), `TermFeed` off the UI thread, `Node.Grid`, `Terminals`, `Tasks` |
| [0020](0020-commands.md) | Commands | 2026-12-02 | `Command` data, a `Keymap` the user's `~/.lotuspad/keymap` overlays, one `CommandRegistry`, the palette |
| [0021](0021-looks.md) | Looks | 2026-12-03 | VS Code's Light and Dark Modern by default; `VsTheme` maps any VS Code theme onto the tokens; views name no colour |
| [0022](0022-pointer-shapes.md) | Pointer shapes | 2026-12-03 | `lotus.api.Cursor` through `Style.cursor`; `Cursors.at`; `SetCursor` only when it changes |
| [0023](0023-library-sources.md) | Library sources | 2026-12-03 | definitions outside the project open as read-only copies in `~/.lotuspad/sources` (`Library`, jdtls `classFileContents`) |
| [0024](0024-hover-and-press.md) | Hover and press | 2026-12-03 | `Kit.hover()` and `pressed()` veils; every pressable hovers (`HoverLawTest`) |
| [0025](0025-buttons.md) | Buttons | 2026-12-03 | flat buttons: PRIMARY, SECONDARY (tonal), OUTLINE, GHOST; Settings rows and the save bar |
| [0026](0026-links-with-the-command-key.md) | Links with the command key | 2026-12-03 | the lexer picks names, the server confirms a definition (`Code.Answers`) before an underline shows |
| [0027](0027-panel-widths.md) | Panel widths | 2026-12-03 | the content keeps `CONTENT_BASIS`; side panels are fixed widths with `shrinkTo`; splitters drag 1:1 |
| [0028](0028-language-servers.md) | Language servers | 2026-12-03 | found on `PATH` or managed in `~/.lotuspad/servers` (`ManagedServers`, `ServerSources`, `Archive`); `servers.json` |
| [0029](0029-agent-chat.md) | Agent chat | 2026-12-03 | `Style.selectable`, Markdown replies, what folds (`Chat`), one searchable model menu (`ModelMenu`), the right panel's sections |
| [0030](0030-agent-files.md) | Agent files | 2026-12-03 | the right panel holds the session's changes; every way to a file the agent made opens it |
| [0031](0031-context-usage.md) | Context usage | 2026-12-03 | `AgentEvent.Usage` as each backend reports it, never made up; `ContextUse`; the effort chip; account limits and cost in the composer (`RateLimits`, `Spending`) |
| [0032](0032-gutter-and-hover.md) | Gutter and hover | 2026-12-03 | diff bars, numbers, a fold column; the hover tint after 300 ms; answers cached per text |
| [0033](0033-sub-agents.md) | Sub-agents | 2026-12-03 | `AgentEvent.SubAgent` and `Within`, a nested `Session.SubAgent`; Codex threads, Claude Code's Task; `SubAgentsView` |
| [0034](0034-steering.md) | Steering | 2026-12-03 | Enter steers a busy session, ⌘↩ queues; `Session.Steer`; how each backend takes it |
| [0035](0035-keys.md) | Keys | 2026-12-03 | Zed's shortcuts per platform (`ZedKeys`), sequences (`Chords`), contexts as boxes |
| [0036](0036-context-menus.md) | Context menus | 2026-12-03 | `Anchor.placement`: at the pointer as macOS does, flipped only when it must |
| [0037](0037-agent-file-viewer.md) | Agent file viewer | 2026-12-04 | right-panel file tabs, links to review targets, and a session feedback queue |
| [0038](0038-references.md) | References | 2026-12-04 | a results tab of excerpts (`References`, `ReferencesView`), peeked beside; a popup for a short choice |
| [0039](0039-stability.md) | Stability | 2026-12-04 | a `Fault` per phase, the last good tree stays; `Report` and `Watchdog`; language server and backend time limits; heavy cases bounded |
| [0040](0040-agent-cost.md) | Agent cost | 2026-12-04 | `TokenBench`, provider caching (`Caching`), plain-text tools, instructions and outputs cut |
| [0041](0041-compaction-and-context.md) | Compaction and context | 2026-12-04 | a background summary at the model's share (`Compaction`, `CompactAt`); what a request carries (`Context`) |
| [0042](0042-middle-button.md) | Middle button | 2026-12-04 | `onMiddlePress`; every tab closes with it |
| [0043](0043-folder-panel-and-editor-panes.md) | Folder panel and editor panes | 2026-12-04 | Zed's row picking (`Picked`, `onPressHeld`), asking the agent about rows, the Editor view's panes, drag to split (`Panes.Zone`) |
| [0044](0044-closing-and-selections.md) | Closing and selections | 2026-12-04 | closing an edited tab asks (`Unsaved.Ask`); a selection marks its other occurrences (`Occurrences`) |
| [0045](0045-markdown-preview-and-mermaid.md) | Markdown preview and Mermaid | 2026-12-04 | `Pad.Preview` tab drawn by `MarkdownView`; Mermaid flowcharts, sequence, class and state diagrams, Gantt and pie charts as `Node.Drawing`, groups laid out as compound graphs |
| [0046](0046-workspace-restore.md) | Workspace restore | 2026-12-04 | a `Workspace` value per folder: tabs, panes, carets, scroll, folds, sessions, terminals; `--fresh` |
| [0047](0047-history-menu.md) | History menu | 2026-12-04 | sessions by day (`SessionList`); a file that cannot be read is a quiet row |
| [0048](0048-status-bar.md) | Status bar | 2026-12-04 | Zed's quiet line (`StatusBar`): the Projects toggle, problems, server activity, caret; give-up ranks |
| [0049](0049-inline-diff-hunks.md) | Inline diff hunks | 2026-12-04 | `InlineBlock` rows in the editor; a gutter bar opens its change (`Hunks`): stage, restore |
| [0050](0050-activity-bar.md) | Activity bar | 2026-12-04 | the Editor view's column of sidebar pages (`ActivityBar`); every new page gets its icon there |
| [0051](0051-startup.md) | Startup | 2026-12-04 | `Startup` marks time a launch; packages ship an AOT cache made by one launch; no build-time generation for now |
| [0052](0052-harness-agent.md) | On HarnessAgent | 2026-12-04 | `HarnessAgent` around the `ReActAgent`: the conversation kept on disk (`Memories`), large results to files, a guard against a full window (`WindowGuard`) |
| [0053](0053-outline.md) | Outline | 2026-12-04 | a sidebar page of the shown file's symbols as a tree (`Outline`): the caret's symbol lit, a press goes there, folds; ⇧⌘B |
| [0054](0054-problems-tab.md) | Problems tab | 2026-12-04 | the problems as a results tab like Zed's project diagnostics (`Problems`): titled by the counts, messages under their lines, filterable by severity and text, following the servers |
| [0055](0055-paste-into-chat.md) | Pasting files and pictures into the chat | 2026-12-04 | the composer's paste key takes copied files and pictures (`Editor.onPasteFiles`, `lotus.desktop.Pasteboard`), mentioned so pictures go as images |
| [0056](0056-composer-attachments.md) | Attachments in the composer | 2026-12-04 | a draft's `@file` mentions as chips above its text (`Mentions`, `HarnessView.attached`): a picture shows its thumbnail, a file its name |
| [0057](0057-diff-tabs.md) | Diff tabs | 2026-12-04 | a larger diff dialog with **Open in New Tab** (`GitPanel.OpenInTab`, `Pad.Diff`), and no **Open in Editor** in the editor view |
| [0058](0058-settings.md) | Settings | 2026-12-04 | settings as data (`Setting`, `SettingsCatalog`, `Options`) on Zed's pages with a search; `settings.json` with Zed's keys, a project's over the user's; what was taken from Zed and what was not |
| [0059](0059-incremental-frames.md) | Incremental frames | 2026-12-04 | the same node instance is the same layout (`Layout.measure` with the last `Measured`); views memoize unchanged parts (`HarnessView.PARTS`); no new state, no new frame; `Index` |
| [0060](0060-sessions-saved-by-blocks.md) | Sessions saved by blocks | 2026-12-04 | format 6: each text once, a later version as line edits (`TextDelta`); later saves add a block of what changed (`SessionCodec.append`); a cut block is passed over; the last line is the summary |
| [0061](0061-windowed-transcript.md) | Windowed transcript | 2026-12-05 | a windowed column measures every keyed child but places only those near the view (`Style.windowed`, `Windows`); scrolling past them lays out again without the view (`Loop.window`); returning children neither enter nor leave |
| [0062](0062-inlays-and-paints.md) | Inlays and paints | 2026-12-05 | text inside a line with no index of its own (`Inlay`) and styles over ranges (`Paints`) in the editor; Lotuspad asks servers for inlay hints and semantic tokens (`Decor`), carried through edits until the next answer |
| [0063](0063-editor-toolbar.md) | Editor toolbar | 2026-12-05 | a bar above each editor: breadcrumbs (the path, the caret's symbols from the outline, `Outline.path`) and quick actions (Find, Inline Assist, the Selection menu and Editor Controls, `Toolbar`); `toolbar.*` settings |
| [0064](0064-zoomable-pictures.md) | Zoomable pictures | 2026-12-05 | a bar of zoom steps, Fit and 100% over a picture, a double press between them, the zoom keys on a picture tab (`Pictures`); the scale kept by path in `Workspace.Live.zooms` |
| [0065](0065-run-buttons.md) | Run buttons | 2026-12-05 | `GutterButton`s drawn over line numbers; `Runnables` finds entry points and tests by language and runs them with the build around the file in a terminal tab |
| [0066](0066-extensions-and-themes.md) | Extensions and colour themes | 2026-12-05 | extension manifests, the store in `~/.lotuspad/extensions`, colour themes from Open VSX with details and checked installs (`Gallery`), Select Color Theme with a live preview (`ThemePicker`) |
| [0067](0067-agent-plugins.md) | Agent plugins, skills and MCP servers | 2026-12-05 | plugins and marketplaces in the shape other agents share, kept in `~/.lotuspad/plugins`; the right panel's Customize section lists them and adds MCP servers, skills, commands, subagents and plugins |
| [0068](0068-backend-conversations.md) | A backend's own conversation | 2026-12-05 | a session keeps the id its backend knows it by (`Session.Backend`, `AgentEvent.Backend`) and resumes it after a launch (`Outgoing`); format 7 writes it; a Task's result is the sub-agent's report |
| [0069](0069-our-own-jwm.md) | Our own JWM | 2026-12-05 | JWM 0.4.25's sources in `lotus-jwm`; the macOS library built here (`native/build-macos.sh`), Windows and Linux from the published jar |
| [0070](0070-render-thread.md) | A render thread on macOS | 2026-12-05 | the UI thread records a `Picture`, `lotus-render` replays and presents it, newest first (`Presenter`, `MetalLayer`); a new size drawn at once with the window's transaction; the display link rests |
| [0071](0071-generational-zgc.md) | Generational ZGC | 2026-12-05 | every packaged Lotuspad runs `-XX:+UseZGC`; its AOT cache is made with the same collector |
| [0072](0072-compositor.md) | Drawing that does not wait for the program | 2026-12-05 | scroll as a translation, boxes placed relative to their parent, a `Scene` of retained parts composed at a time, composed by the render thread on macOS; a model thread left out for now |
| [0073](0073-accessibility.md) | Accessibility | 2026-12-05 | accepted, steps 1 to 6 built (the macOS bridge and its text not yet checked on a Mac, the Windows bridge not on Windows, announcements not with a reader; Linux checked through AT-SPI in CI): semantics as data (`Access`, `Role`), roles in the kit and Lotuspad with every control named, a pure `AccessTree` reused by identity, reader actions as `Interaction` events, AccessKit's C library through FFM on macOS, Windows and Linux, text runs with selection and text actions, toasts, turn ends and task ends announced, nothing built while no reader listens |
| [0074](0074-sandbox-writes.md) | Letting a backend's sandbox write .git | 2026-12-05 | A failed command that names `.git` (`SandboxWrites.deniedGit`) asks in the conversation; Allow adds the repository's `.git` to Codex's `writable_roots` or Claude Code's `sandbox.filesystem.allowWrite` and has the agent try again; every app-server turn carries the roots |
| [0075](0075-generative-ui.md) | Generative UI in the conversation | 2026-12-06 | A reply's ```` ```a2ui ```` block of A2UI v0.9 components is drawn in place by `lotus.a2ui` (`Surface`, `SurfaceView`, `Charts`); inputs keep their values per block (`Chat.forms`) and a pressed button sends its action as the next request; every backend is told the catalog (`UiBlocks`) |
| [0076](0076-bots-and-spawned-sessions.md) | Bots, and sessions an agent starts | 2026-12-06 | The user's bots (provider, model, effort, mode, instructions, worktree) in a panel under Projects, overridden per session; an agent starts a session with one in a tab of its own, reads where it is and tells it more (`list_bots`, `spawn_session`, `session_status`, `message_session`): own agent's tools, a loopback MCP server for Claude Code and Codex |
| [0077](0077-review-bands-and-unfolding.md) | Review: dense rows, unfolding, bands between the sides | 2026-12-06 | Review rows a fixed 18 px at 13 px code (`DiffCode.dense`); folded context unfolds 20 lines up or down, or all (`Unfold`, `Review.Expand`); Split draws each side in its own column joined by curved bands (`Ribbons`), with Keep and Revert per hunk |
| [0078](0078-binds-and-splits.md) | Binds and splits | 2026-12-06 | `ui.bind` and `ui.split` drawn again only when what they read of the one model changes, resolved before layout (`Binds`); a box's children checked once; the transcript as one split. |
| [0079](0079-trusting-project-configuration.md) | Trusting a project's configuration | 2026-12-06 | A project's server `command` and its `terminal.shell`, `terminal.env` and `terminal.detect_venv` apply only once the user trusts the file as it is (`Trust`, by path and SHA-256, in `~/.lotuspad/trusted.json`); the rest applies at once; asked once in a dialog (`Trusting`) with Trust and Not now; a project's Claude Code and Codex files load only once trusted |
| [0080](0080-waiting-icons.md) | Waiting icons as flipbooks | 2026-12-06 | `Cycle.Frames`, a flipbook of drawings that asks for a frame only when its page changes; `lotus.kit.Spinners` (orbit, sparkle, wave, equalizer, moon, braille, blob); Lotuspad's `agent.spinner`: a kind, the ring, or a different one each turn |
