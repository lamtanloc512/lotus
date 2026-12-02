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

3. **Functional core, OOP shell.** `update`, `view`, `layout`, `diff` are pure functions. Native resources and the event loop are encapsulated objects.
4. **Every law has a property test** (jqwik). Core code does not merge without tests.
5. When reviewing, run the checklist at the end of each relevant skill.
6. **Bilingual docs.** `SKILL.md`, `CLAUDE.md`, `README.md` and `docs/**/*.md` are English (read by agents). Each has a Vietnamese reader copy beside it (`*.vi.md`). Change one, change the other in the same commit.

## Decisions (2026-12-02, see `docs/research/gpui-rune.md`)

- Both handler styles: `S -> S` functions (`Program.simple`) and `Msg` + `update` (`Program.of`).
- Layout: our own flexbox subset in pure Java, in `lotus.core`.
- Renderer: Skia through Skija first, behind the `lotus.render` interface.
- Animation: a separate pure module, `lotus.motion` (analytic `Spring` and `Track`). The runtime animates; views state targets (`hover`, `transition`). Time is a clock in the `Interaction` state (`Tick`), virtual in headless.
- Design system (2026-12-02): the Auvyx components' default look from `auvyx-kits`, in `lotus.kit`. Views use its tokens and components only. Fonts belong to the theme: the platform's own by default (`Fonts.platform()`; code in each platform's monospaced font: SF Mono, Cascadia Mono or Consolas, the desktop's `monospace`), the bundled Auvyx faces on request (`Fonts.auvyx()`). A family can be a CSS-like stack (`"Cascadia Mono, Consolas, Courier New"`), so code never falls back to a proportional font. Text sits on CSS half-leading baselines, so it centres like in a browser.
- Controls (2026-12-02): one shape for every control, the file tab's: a quiet rounded pill. `Kit.Size` (XS, SM, DEFAULT, LG) names a row of `Metrics` (height, corner radius, side padding, icon gap, icon size, text size), derived from the theme's spacing, radius and type scale and multiplied by its text scale (Prefs' `uiSize`), so the workbench font size is the one knob. SM is the tab (7 units, 13 px text, radius md), DEFAULT is 8 units. Buttons of every variant, `iconButton`, `segment`, `tab`, `item` (a quiet pressable row or chip), menu rows, `toggle` and inputs (`input(..., size)`, and `framed` plus `lineEditor` for a one-line editor that needs captures or a selection request) read the table; views pick a size and write no radius or control height of their own. A jqwik law in the kit (`MetricsLawsTest`) and one laid out in Lotuspad (`ControlsLawTest`) keep a button, an icon button, a segment and an input of one size equally tall, with one corner radius and one label baseline.
- Rows shrink overflowing children like CSS `flex-shrink: 1`, never below min-content. A child with a give-up rank (`giveUp(n)`) gives its width back before the rest, highest rank first, and goes to nothing if it must; a text with `keepEnd()` is cut at its start behind an ellipsis. Lotuspad's status bar uses both: the file's folder, the language server's text, the encoding and the rest go in a fixed order, the caret and the problem counts last.
- Text (2026-12-02): glyphs are drawn without hinting, at sub-pixel positions, as macOS draws them. Skia's paragraphs break and measure lines; `SkiaText` shapes each line again with an unhinted font and draws the glyph runs (a test checks it matches the paragraph's pixels when hinted the same).
- Window chrome (2026-12-02): icons are vector data (`lotus.api.Icon`, shown by `Node.Graphic`; the Lucide set in `lotus.kit.Icons`). A program may draw its own title bar (`WindowOptions.titlebar(DRAWN)`, `Box.dragWindow()`); the macOS menu bar is data (`lotus.api.Menu`, items press keystrokes) and is installed when the app finishes launching, which is when JWM replaces the bar with its own, and again whenever a window takes focus and the bar is found not to be ours (`MacApp.keepMenus`, `ensureMenus`; the bar's contents are the pure `MenuBar`). AppKit calls the JWM lacks go through the Foreign Function API in `lotus.desktop` (`Objc`, `MacApp`), main thread only.
- Agent harness (2026-12-02, see `docs/research/agent-harness.md`): the coding agent is AgentScope Java's `ReActAgent` with our own `ProjectTools` and `WebTools` (`web_fetch`, asked about in every mode but Auto, never covered by the allowed commands), in `lotus-agent` (class path only: AgentScope's dependencies are not JPMS modules, so Lotuspad runs on the class path too). The session model (`lotus.agent`) is pure and never sees AgentScope types; views reach the agent through `Cmd.stream` and an `AgentPort`. Dialogs are `ui.stack` layers. Settings are a value (`Prefs`, round-trip law) saved through the `Env`; the agent's are `AgentOptions` (steps, allowed command patterns checked by the pure `lotus.agent.Commands`, and whether to read the instruction files: the user's `~/.lotuspad/AGENTS.md`, then the project's AGENTS.md or CLAUDE.md).
- Sessions on disk (2026-12-02, see `docs/research/agent-harness.md`): a session is one text file in `~/.lotuspad/sessions`, written by the pure `lotus.agent.SessionCodec` (versioned; decoding returns a `Result`, never throws; law `decode(encode(s))` is `s`, with a session saved while running coming back idle with a notice). Lotuspad writes it through `SessionStore` as a `Cmd` when a turn ends or pauses, never per token; History lists the project's earlier sessions and reopens one. The model does not remember a reopened session (task 3.2), and the conversation says so.
- Editors (2026-12-02): indentation is `Indent` data on the editor (`editor.indent(...)`: a tab or 1-8 spaces, the characters that open a block, the guide colour; `Indent.detect(text, fallback)` reads a file's unit). What an editor knows about its language beyond colours and indent is `Syntax` data too (`editor.syntax(...)`, default `Syntax.NONE`, which changes nothing): the bracket pairs and quotes that close as typed, step over and wrap a selection (pure functions on `TextEdit`), and whether to do so (Lotuspad's setting "Close brackets and quotes"). The same pairs drive the matching bracket: `Brackets.partner` and `Brackets.at` (pure, same-kind nesting, `Brackets.REACH` characters each way, blind to strings and comments), drawn by the runtime in the editor's `matchStyle` (a style set by the view, like `marks`' look: `Syntax` holds no colours, so Lotuspad keeps one `Syntax` per language) and reached with ⌃M (Ctrl+Shift+\ on Windows and Linux). `Syntax.comment` (`Comment.None`, `Line(token)` or `Block(open, close)`) is what ⌘/ (Ctrl+/) toggles with, `TextEdit.toggleComment`: a pure function that works on the touched lines, leaves blank lines alone and carries the selection over (a block pair is written only around text without the closer and taken off only a single comment, else nothing changes). Syntax colours are named with TextMate scopes and looked up in a `SyntaxTheme` (`lotus.kit`): the Auvyx default from theme tokens, or a `.tmTheme` or VS Code theme imported with `SyntaxTheme.parse`.
- Command-click (2026-12-02): holding the platform's command key alone (⌘ on macOS, Ctrl elsewhere; Ctrl-click on a Mac is the host's secondary click and stays the context menu) and clicking a character follows a name, as in VS Code and Zed. It is a feature of the editor node, asked for through `Assist.Links` (`editor.onCommandClick`, `onCommandOver`, `link(range, look)`): the runtime reports the index of the character under the pointer (never past a line's end, in the gutter or on the minimap; what is a name is the program's to decide), the view shows the range it keeps as a link (underlined in `look`'s colour, the pointing hand while the key is held over it), and an editor that asked for nothing is unchanged. The runtime learns the modifiers from `Interaction.Held`, which a host sends with each mouse event and key event (modifier keys alone included) and as empty when the window loses focus; it is state in `Interaction.Reach`, so the underline and the hand appear on the key event or the mouse move that follows the key going down and go away on the key event or mouse move after it comes up, with no polling. A command press places the caret and selects as a plain press does, so a drag still selects; the click is reported when the button comes up on the same character with nothing selected, after the caret message. Double and triple clicks are as without the key. `Headless.hold`, `holdCommand` and `release` hold keys in tests, and `cursor()` reads the last cursor shape. Lotuspad answers by asking the server for the definition at the caret (`Code.CommandClicked`, through the same `lookFor` and `GoTo` as F12, so Go Back returns), only on a name (`Lsp.wordAt`) in a file a server serves.
- Minimap (2026-12-02): a press on the band grabs it where it landed, a press elsewhere centres the band on the pointer, and either goes on as a drag until the button comes up, also beyond the strip (the pointer counts as at the nearest point of the strip, so nothing else reacts, no text is selected and no hover opens). One pure function, `MiniScale` in `lotus.core`, maps pointer to scroll for the press, the drag and the band's drawing; the grab lives in the editor's `Area`. A file whose miniature is taller than the strip shows a window of it that slides with the editor, and the drag follows that window.
- Pictures (2026-12-02, see `docs/research/pictures.md`): `Node.Picture` (`ui.picture(image)`) shows an `Image`, a value holding the encoded bytes with the format and pixel size read from the header in pure Java (`Image.of`: PNG, JPEG, GIF, WebP, BMP; never throws), so layout sizes it without decoding. Make the image once where the file is read and keep it in the state. Layout keeps its proportions when one side is free; `Layout.fit` draws it inside its box, centred (`CONTAIN` or `SCALE_DOWN`). The renderer decodes each instance once, frees it when the program drops it (weak reference) and bounds the cache; a picture it cannot decode is a faint tile, never an exception.
- Windows (2026-12-02): JWM (JetBrains Window Management) for windows and input, Skia's GPU backends for drawing, in `lotus.desktop`. Headless and windowed hosts run the same `Loop` and `Interaction` machine.
- Scrolling (2026-12-02): `scrollY(START | END)` on a column; offsets are runtime state in `Interaction` (by `NodeId`), applied after layout and before hit-test and paint, never seen by `view`. `END` follows new content while the user is at the end.
- Keyboard (2026-12-02): bindings as data on boxes (`onKey("mod-s", msg)`, bubbling from the focused node), focus as a `NodeId` in the runtime, controlled text inputs whose caret, selection and IME composition the runtime owns. macOS conventions first (`mod` = Command, ⌥/⌘ editing keys).
- Git (2026-12-02, see `docs/research/git.md`): Lotuspad runs the installed git command line and reads its machine formats (porcelain v2 with `-z`); no JGit. Values and parsers are pure in `lotus.git` (`Git`, `Patch`, `Gutter`), effects go through `GitPort` from commands. Reads pass `--no-optional-locks`; git 2.36 or later. Task 4.3 (2026-12-02): Lotuspad shows git beside the text. Diff bars in the editor's gutter are `editor.gutterMarks(List<GutterMark>)` (a general feature of the editor node: line ranges with a colour chosen by the view, drawn inside the gutter's own room so the text never moves, plus ticks in the minimap; `GutterMark` in `lotus.api`, `Interaction.Bar` in the drawn view, listed in the tree dump as `gutterMarks=from..to=#colour`). The base is the file's text in HEAD (`GitPort.show`), read once per file and again when HEAD moves; the marks follow each edit at once (`Gutter.follow`, on lines without the empty line after a final break) and a pause of 300 ms makes them exact with a line diff in a command (`Changes.marks`, `lotus.agent.Diff` into `Patch.of` into `Gutter.marks`); git is never asked on a key press. A file HEAD lacks shows every line added when the status says it is untracked or added, nothing when it is ignored or the repository has no commit; no repository, no git, a failure, a binary or a file over 2 million characters show nothing and say nothing. The folder panel tints names by `Git.tints` (one `git status --ignored` per repository, run by the pure machine `Changes.Run`: at most one at a time, a burst of requests leaves one more run, not one each; asked at launch, when the folder changes, on the watcher's `Changed`, after a save), with ignored paths dimmed and not tinting their folder; the watcher also follows the repository's `.git` folder and `.git/refs/heads` (`Changes.gitFolders`; the folder a linked worktree's `.git` file names), so a commit, a checkout or staging read the status again. The state is `Changes.State` inside `Projects.State`; the port is `Pad.Env.git`, `GitCli` found in the login shell's `PATH` as the language servers are (`Lotuspad.git`).
- Processes (2026-12-02, see `docs/research/pty.md`): pseudo-terminals through the Foreign Function API (`posix_openpt` and `posix_spawn` with `POSIX_SPAWN_SETSID` on macOS and Linux, ConPTY on Windows), no pty4j and no native library of our own. Never `fork` in the JVM. Processes are reached through `ProcessPort` in `lotus.process`, by a `ProcessId` the model picks; their events (`Started`, `Output` as raw bytes, `Ended`) arrive through `Cmd.stream`.
- Commands (2026-12-02, see `docs/research/command-registry.md`): a command is data (`Command`: id, title, category, and either a state-to-`Optional<Msg>` function or a keystroke the focused text field handles); keys are a separate `Keymap` of rules by context that the user's key map overlays (`defaults.then(user)`); one `CommandRegistry` gives the `onKey` bindings, the menu bar and the palette, and `problems` checks references and conflicts on every platform. In `lotus.pad` until a second program needs it.

## Modules

| Module | Role | Paradigm | Status |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (a picture's bytes, format and size, read from its header): public types | FP | built |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (exact position and velocity, retarget keeps both) | FP | built |
| `lotus.process` | Processes on pseudo-terminals or pipes: `ProcessPort` (run, write, resize, stop, the registry of running processes), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail` | FP values + OOP port | port and laws built; implementation planned |
| `lotus.core` | Flexbox layout, hit test, tree dump, the shared `Loop` (Model-Update-View, commands inline or on virtual threads), the `Interaction` machine (pointer, focus, key bindings, text editing with IME composition, scrolling), headless host, and in `lotus.core.vt` the terminal's pure VT parser and screen (`VtParser`, `Screen`, `Terminal`; bytes in, an immutable screen out; the package doc lists the supported sequences) (built); keyed diff (planned) | FP core + OOP runtime | partly built |
| `lotus.kit` | Auvyx design system: `Theme` tokens, `Type` scale, `Kit` components, bundled fonts (OFL, see `lotus-kit/NOTICE`), `SyntaxTheme` (TextMate and VS Code themes) | FP | built |
| `lotus.render` | Skia (Skija 0.143.18): text measuring, painting (pictures decoded once and cached, `PictureCache`), PNG snapshots | OOP, local mutation | built |
| `lotus.desktop` | Real windows: JWM 0.4.25 for windows and input, Skia on the GPU; `Desktop.run(program, options, text)` | OOP shell | built (mouse, keyboard, clipboard, IME) |
| `lotus.examples` | Sample apps (counter, agent panel), `Gallery`, which renders them to PNG, and `DesktopDemo`, which opens them in a window | FP views | built |
| `lotus.git` (`lotus-git`) | Git as values: `Git` (status, tree tints, branches, worktrees, blame, and the arguments each parser reads), `Patch` (one file's hunks: parse, render for `git apply`, apply, build from a line diff), `Gutter` (diff marks that follow edits), and the `GitPort` interface; `GitCli`, the engine that runs the git command line (reads only); a spike test runs the real git | FP core + port interface + OOP engine | built (writes planned, task 4.4) |
| `lotus.agent` (`lotus-agent`) | Coding agent: pure session model (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) and the AgentScope bridge (`lotus.agent.scope.Agents`, `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` for an Anthropic Console account through `ant auth`), and OpenAI's Codex command line as a second backend (`lotus.agent.codex`: pure `CodexEvents`, the `Codex` runner) | FP core + OOP bridge | built |
| `lotus.pad` | Lotuspad, an agent harness (sessions, tool cards, approvals, diffs in dialogs) and a Notepad++-style editor: its own title bar with tab pills and a menu bar on macOS, reopens the last folder (⌘O for another), folder panel with icons that follows the disk (`FolderWatcher`), preview tabs (italic until a double click or an edit), right-click menus (`Menus`), a resizable sidebar and right panel that close when dragged too narrow, a Claude-style composer (multi-line, lists, + menu, mode, model and effort, context ring), session tabs with a History menu, a projects panel (git branch and worktrees, `Projects`), and a right-hand panel (context, changes, or the conversation beside code), notifications (`Toasts`), workbench font settings, language servers through LSP4J (`LspClients`, pure `Lsp` and `Code`: problems, completion, hover (a card that stays while the pointer is on its word or on it, scrolls, shows Markdown through the pure `Markdown` reader and opens its links: `file:` at a line through Go to Definition's path, `http(s):` in the browser), definition, implementation, type definition, signature help, document highlight, references, rename with prepare, code actions and quick fixes, symbols in a file (⇧⌘O) and in the project (⌘T) as `Symbols` pickers, format, ⌘-click (Ctrl-click on Windows and Linux) on a name as Go to Definition with the name underlined while the key is held; back and forward; edits that change several files are a pure `Lsp.WorkspaceEdit`, applied in memory to open documents and byte for byte on disk to the rest, where the protocol's line counting ignores a byte order mark; a server's own edit is refused when it names an older version than the one last sent), a minimap, diff bars in the gutter and status tints in the folder panel (`Changes`), tabs that hold text, a picture or a file it cannot show (`Pad.Tab`: `Doc`, `Picture`, `Other`, told apart by `Disk.read` from the file's bytes; text commands take a `Doc`), ⌘P, find and replace, syntax colours with imported TextMate themes (⇧⌘T), smart indent and guides, status bar, safe ⌘Q (`lotus.pad.Lotuspad [folder] [--dark] [--syntax theme]`) | FP views, disk work as `Cmd` | built |
| `lotus.platform` | What JWM lacks: accessibility | OOP | planned |

`lotus.api`, `lotus.motion`, `lotus.process` and `lotus.core` may only `requires java.base` (and each other); `lotus.api` reads `lotus.motion` for `Spring`.

## Build

Maven 3.9 with a JDK 25 on `JAVA_HOME`. The `lotus-ui` cloud environment's setup script installs Temurin 25 at `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

On Linux, Skia needs `libEGL.so.1` (`apt-get install -y libegl1`). Render the examples to PNG after `mvn -q install -DskipTests`:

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

Build `Lotuspad.app` for macOS (its own Temurin 25 runtime and icon; unsigned) after `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (or `x64`).

Run Lotuspad on a folder (build first; on macOS JWM may need `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Look at the PNGs before calling a UI change done.

Each Maven module is a JPMS module (`src/main/java/module-info.java`). Tests use JUnit 5, jqwik and AssertJ and run on the class path.

## Working with the repo

Before each task: `git fetch origin main` and work on the newest code. Before pushing, fetch again; if main moved, rebase.
