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

Each decision is an ADR in `docs/adr/`. Find the ADR of an area in the index, [`docs/adr/README.md`](docs/adr/README.md), and read it before changing that area; a new or changed decision is an ADR (both languages) with its row in the index, in the same commit.

## Modules

| Module | Role | Paradigm | Status |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`, `Image` (a picture's bytes, format and size, read from its header), `Cells` (what a `Node.Grid` shows), `Offstage` and `Cycle` (how a box enters, leaves and moves by itself), `Cursor` (the mouse pointer's shape over a box), `Viewport` (the line at an editor's top and its closed folds), `Drawing` (a vector drawing of paths and one-line labels, shown by `Node.Drawing` at its size, scaled down as a whole to the width it gets), `Inlay` and `Paints` (text an editor draws inside a line, styles laid over its ranges): public types | FP | built |
| `lotus.motion` | `Spring(duration, bounce)`, `Track` (exact position and velocity, retarget keeps both) | FP | built |
| `lotus.process` | Processes on pseudo-terminals or pipes: `ProcessPort` (run, write, resize, stop, the registry of running processes), `Launch`, `ProcessEvent`, `Exit`, `ProcessState`, `OutputTail`; `PipeProcesses`, the port on pipes, which the agent's background commands run on; `PtyProcesses`, pseudo-terminals on macOS and Linux; `Processes`, the two as one | FP values + OOP port | built (ConPTY planned) |
| `lotus.core` | Flexbox layout, hit test, tree dump, the shared `Loop` (Model-Update-View, commands inline or on virtual threads), the `Interaction` machine (pointer, focus, key bindings, text editing with IME composition, scrolling, motion with `Stage`: boxes entering, ghosts leaving, cycles), headless host, and in `lotus.core.vt` the terminal's pure VT parser and screen (`VtParser`, `Screen`, `Terminal`; bytes in, an immutable screen out; the package doc lists the supported sequences), `TermCells`, `TermKeys` and `TermFind` (find in the scrollback and screen), and `Grids`, which sizes a `Node.Grid`, and the accessibility tree (`AccessTree`, `Interaction.Read`, ADR 0073) (built); keyed diff (planned) | FP core + OOP runtime | partly built |
| `lotus.kit` | Auvyx design system and the looks: `Theme` tokens, `Type` scale, `Kit` components, bundled fonts (OFL, see `lotus-kit/NOTICE`), `SyntaxTheme` (TextMate and VS Code themes), `Look`, `VsTheme` and `Colors` (VS Code themes as looks, contrast), `Motion` (the kit's springs, distances and periods), `Spinners` (waiting icons as flipbooks) | FP | built |
| `lotus.a2ui` (`lotus-a2ui`) | A2UI v0.9 surfaces as values and views: `Surface` (messages folded into one surface), `Data` (the model by JSON pointer), `Functions` (the calls a prop may make: formats, checks, logic), `SurfaceView` (drawn with `lotus.kit`), `Charts` (bar, line and pie as a `Drawing`), `Signal` (what the user does); requires only `lotus.kit` | FP | built |
| `lotus.render` | Skia (Skija 0.143.18): text measuring, painting (pictures decoded once and cached, `PictureCache`), PNG snapshots | OOP, local mutation | built |
| `lotus.jwm` (`lotus-jwm`) | JWM 0.4.25 kept here: windows, input, the display link and the GPU layers; the macOS library built from `native/` (ADR 0069) | upstream's OOP | built |
| `lotus.desktop` | Real windows: JWM (`lotus.jwm`) for windows and input, Skia on the GPU (on macOS a render thread replays each recorded frame, ADR 0070); `Desktop.run(program, options, text)`; screen readers through AccessKit (`AccessKit`, `AccessUpdate`, `AccessBridge`, `Win32`, ADR 0073): VoiceOver, Narrator, Orca | OOP shell | built (mouse, keyboard, clipboard, IME, the screen reader bridges) |
| `lotus.examples` | Sample apps (counter, agent panel), `Gallery`, which renders them to PNG, and `DesktopDemo`, which opens them in a window | FP views | built |
| `lotus.git` (`lotus-git`) | Git as values: `Git` (status, tree tints, branches, worktrees, blame, and the arguments each parser reads), `Patch` (one file's hunks: parse, render for `git apply`, apply, build from a line diff), `Gutter` (diff marks that follow edits), and the `GitPort` interface; `GitCli`, the engine that runs the git command line (reads, and writes one at a time per repository); `Permalink` (a link to lines of a file on GitHub, GitLab or Bitbucket from a remote's address, a commit, a path and lines), reads of a repository's remotes and of a file's history (`Git.remotes`, `Git.history`, bounded to 100 commits); a spike test runs the real git | FP core + port interface + OOP engine | built |
| `lotus.agent` (`lotus-agent`) | Coding agent: pure session model (`AgentEvent`, `Session`, `SessionCodec`, `FileChange`, `Diff`) and the AgentScope bridge (`lotus.agent.scope.Agents` on `HarnessAgent`: `Harness`, `Memories`, `WindowGuard`; `ProjectTools`, `WebTools`, `AgentSettings`, `ConsoleLogin` for an Anthropic Console account through `ant auth`; `Services`, the named OpenAI-compatible services, and `Catalog`, a service's list of models read purely and fetched over HTTPS; keys are kept per host in `AgentSettings.keys`, law: going to another service and back gives the key back), and OpenAI's Codex command line as a second backend (`lotus.agent.codex`: pure `CodexEvents` and `AppServerEvents`, the `Codex` runner and `CodexServer`, which stops to ask; its sign-in and models are asked of a short-lived `codex app-server`, `account/read` and `model/list`, and shown in Settings), and Anthropic's Claude Code command line as a third (`lotus.agent.claude`: pure `ClaudeEvents` and `Control`, the `ClaudeCode` runner, one stream-json process per session that stops to ask; its `AskUserQuestion` is a pure `lotus.agent.Questions` the user answers on Lotuspad's `QuestionCard`, ADR 0086), and OpenCode's own server as a fourth (`lotus.agent.opencode`, ADR 0083: pure `OpenCodeEvents` and `SignIn`, the `OpenCode` runner over `opencode serve` on loopback with the password it prints, kept in memory, sessions, events and permission requests as approval cards; its browser sign-in is OpenCode's own, and Lotuspad never reads its credentials), and one setup for every provider (`lotus.agent.setup`, ADR 0082: `Switches` per target as a monoid of layers, `Import` and `Ledger` that import once from Claude Code and Codex, `Effective` and `Projection` that hand each run its MCP servers, plugins, skills and subagents; `SetupStore`, `Importer`, `RunFolder`), and MCP servers' secrets kept out of files (ADR 0095: `lotus.agent.secrets.Secrets`, the system's keyring through FFM or `secrets.json` mode 600; `References` resolved when a run starts; scopes `McpScope`; `McpProbe` tries a server with the agent's client) | FP core + OOP bridge | built |
| `lotus.pad` | Lotuspad (the Model-Update-View core in `lotus.pad`; the libraries it uses in subpackages `lsp`, `syntax`, `text`, `markdown`, `diff`, `files`, `look`, `commands`, `terminal` and `agent`, none of which names a root type, ADR 0089), an agent harness (sessions, tool cards, approvals, diffs in dialogs) and a Notepad++-style editor: its own title bar with tab pills and a menu bar on macOS, reopens the last folder (⌘O for another), folder panel with icons that follows the disk (`FolderWatcher`) and reads as a project: modules, source and test roots, compact packages, and the kinds of Java and Kotlin types in the tree and the tabs (`Tree`, ADR 0091), preview tabs (italic until a double click or an edit), right-click menus (`Menus`), a resizable sidebar and right panel that close when dragged too narrow, Settings › Skills & MCP (`SetupView`: every MCP server, plugin, skill, command and subagent with where it came from and a switch per provider, global or per project, ADR 0082), a Claude-style composer (multi-line, lists, + menu, mode, model and effort, context ring), session tabs with a History menu, grouped by who started whom (`TabGroups`, ADR 0087: a chip that folds, drags and ungroups the group), a session whose worktree is gone shown read-only, a projects panel (git branch and worktrees, `Projects`), and a right-hand panel (context, changes, or the conversation beside code), notifications (`Toasts`) and alerts that ask before what is hard to undo (`Alerts`, ADR 0085), workbench font settings, language servers through LSP4J (`LspClients`, set up per language by `~/.lotuspad/servers.json` and the project's `.lotuspad/servers.json`, read field by field on top: command, off, settings, initialization options (`ServerConfig`, laws: render then parse gives it back, merging is a monoid); a file no installed server serves is served by a server Lotuspad fetches itself when its language is Java, Scala or Kotlin (`Servers`, `ManagedServers`, the Language servers page in Settings), else says so once with an Install button that runs the platform's install line in a terminal tab (or, for rust-analyzer and clangd, fetches it), and a command that ends well opens such files again; Restart Language Servers and saving a `servers.json` start them anew; pure `Lsp` and `Code`: problems, completion, hover (a card that stays while the pointer is on its word or on it, scrolls, shows Markdown through the pure `Markdown` reader and opens its links: `file:` at a line through Go to Definition's path, `http(s):` in the browser), definition, declaration, implementation, type definition, incoming and outgoing calls (one level) and references (as a results tab of excerpts grouped by file, `References`, `ReferencesView`; a short choice of definitions is a popup at the caret), signature help, document highlight, rename with prepare, code actions and quick fixes, symbols in a file (⇧⌘O) and in the project (⌘T) as `Symbols` pickers, format and format selection (`textDocument/rangeFormatting`, the touched lines), ⌘-click (Ctrl-click on Windows and Linux) on a name as Go to Definition with the name underlined while the key is held; back and forward; edits that change several files are a pure `Lsp.WorkspaceEdit`, applied in memory to open documents and byte for byte on disk to the rest, where the protocol's line counting ignores a byte order mark; a server's own edit is refused when it names an older version than the one last sent), a minimap, diff bars in the gutter and status tints in the folder panel (`Changes`), a Git page in the sidebar that lists changes as a list or a tree (`GitTree`), grouped, stages files and hunks, commits, switches branches, fetches, pulls, pushes or publishes, and shows the history with each commit's files (`GitPanel`), an activity bar of the sidebar's pages in the Editor view (`ActivityBar`), the caret line's blame after its text, its commit and Compare with HEAD (`Blame`), a review of a whole session with line comments for the agent, a commit of its files and a pull request (`Review`), tabs that hold text, a picture or a file it cannot show (`Pad.Tab`: `Doc`, `Picture`, `Other`, told apart by `Disk.read` from the file's bytes; text commands take a `Doc`), ⌘P, find and replace, syntax colours with imported TextMate themes, colour themes from extensions installed from a `.vsix`, a `.lotusext`, a folder or Open VSX (`Extensions`, `Gallery`) and Select Color Theme with a live preview (`ThemePicker`, ⌘K ⌘T), smart indent and guides, status bar, a command palette (⇧⌘P), a terminal panel with tabs (`Terminals`) and a task runner (`Tasks`), find and replace across the project in the sidebar's Search page (`ProjectSearch`, ⇧⌘F; Replace All through `Code.applyEdit`), saving that formats, trims and ends with a line break as Settings or the file's `.editorconfig` say (`Saves`, `EditorConfig`, `SaveFixes`), autosave and hot exit (`HotExit`: unsaved files kept at quit and opened again at the next launch), split panes (`Panes`: a tree of panes over the one tab list, kept in line by `Panes.sync`; Split Right ⌘\\, a tab strip per pane, a divider that drags, tabs dragged to reorder or to another pane), encodings (`Disk.decode`: UTF-16 by its mark, UTF-8, else Windows 1252; a file is saved in the charset it was read in, `Disk.encode` naming a character it cannot hold; Reopen or Save with Encoding from the status bar, `Encodings`), safe ⌘Q, and workspace restore (`Workspace`: the session tabs with their unsent drafts, the editor's tabs with carets, scroll, folds and split panes, the panels and the terminals' folders, kept per folder and brought back at launch unless `--fresh` or the setting says not to) (`lotus.pad.Lotuspad [folder] [--dark] [--syntax theme] [--fresh]`) | FP views, disk work as `Cmd` | built |
| `lotus.platform` | What JWM lacks: accessibility (ADR 0073: the tree is built in `lotus.core`; the bridge, AccessKit in `lotus.desktop`, is built for macOS, Windows and Linux) | OOP | planned |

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

The website is `site/` (plain HTML, CSS and JS; its design in `site/DESIGN.md`), served by Railway (project `lotuspad-site`, service `site`, root `/site`, a static build) at https://lotus.auvyx.org/ (also https://site-production-8610aa95.up.railway.app/), rebuilt on every push to main that touches it; its download buttons link to the newest release's files, read from `site/release.json` (written to main by the release workflow after it publishes; GitHub's API only when that file is missing), and Umami in the same project counts visits and download clicks (`site/DESIGN.md`, Analytics).

Build `Lotuspad.app` for macOS (its own Temurin 25 runtime and icon; unsigned unless `SIGN=1` or `SIGN="identity"`, which signs it with `sign-app.sh`: hardened runtime, `Lotuspad.entitlements`; a release is signed with Developer ID and notarized by the release workflow, ADR 0081) after `mvn -q install -DskipTests`: `lotus-pad/packaging/macos/build-app.sh arm64 target/dist` (or `x64`). Every package launches the finished app once to make its AOT cache (`lotus-pad/packaging/train-aot.sh`, a display needed, `xvfb-run` on Linux; the Mac app only on a Mac of its CPU; `NO_AOT=1` skips it), and its launcher reads it with `-XX:AOTCache`. With Rust installed, `build-app.sh` and `app-image.sh` also build AccessKit's library for the screen reader bridge (`lotus-desktop/native/build-accesskit.sh`, ADR 0073); without it the app has no VoiceOver, Narrator or Orca support. Tests of the bridge run against the library named by `LOTUS_ACCESSKIT` and skip without one; `AtSpiBridgeTest` also needs a session bus and `pyatspi` (`dbus-run-session -- mvn …`, as the CI runs it).
Linux and Windows builds come from one jpackage app image (`lotus-pad/packaging/app-image.sh`: launchers `Lotuspad` and `lotus-agent`, jpackage's runtime with `bin/java` kept for the managed language servers): `lotus-pad/packaging/linux/build-appimage.sh target/dist` makes the AppImage (`AppRun` starts Lotuspad, or the agent for `agent …` or a link named `lotus-agent`; without `appimagetool` it leaves the AppDir), `lotus-pad/packaging/windows/build-windows.sh target/dist` the Windows setup wizard (`Lotuspad.iss`, Inno Setup 6: Program Files or the user's own folder, a Start menu entry, an uninstaller) and the zip (Git Bash). jpackage builds only for its own machine, so `.github/workflows/release.yml` builds each on its own runner and publishes them for a `v*` tag; `.github/workflows/ci.yml` runs `mvn verify` on the modules a change can break and those that depend on them (`.github/scripts/affected-modules.sh`); a change only to the site, the docs or Markdown starts no run. Without `--dark` or `--light`, Lotuspad reads the desktop's appearance at launch (`Appearance`: `defaults`, `reg query`, `gsettings`).

Run Lotuspad on a folder (build first; on macOS JWM may need `-XstartOnFirstThread`):

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
/opt/jdk-25/bin/java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

Look at the PNGs before calling a UI change done.

Java is formatted with google-java-format 2.0.0 (Google style: 2-space indent, 100 columns) through Spotless, set in the root `pom.xml`: `mvn spotless:apply` formats every module's sources and tests, `mvn spotless:check` checks them, and run `spotless:apply` before committing (`verify` does not enforce it yet). The root `.editorconfig` says the same for editors. `.git-blame-ignore-revs` lists the formatting commits, which `git blame` skips (`git config blame.ignoreRevsFile .git-blame-ignore-revs`).

Each Maven module is a JPMS module (`src/main/java/module-info.java`). Tests use JUnit 5, jqwik and AssertJ and run on the class path. Lotuspad's tests hold macOS's conventions on every machine (`-Dlotus.platform=mac` in `lotus-pad/pom.xml`; `Platform.current()` reads `lotus.platform` before `os.name`): they drive a headless window as a Mac, so the key map must be the Mac's too. A test about another platform's keys passes that platform explicitly.

## Working with the repo

Before each task: `git fetch origin main` and work on the newest code. Before pushing, fetch again; if main moved, rebase.
