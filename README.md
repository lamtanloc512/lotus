<p align="center">
  <img src="lotus-pad/packaging/macos/Lotuspad-1024.png" width="112" alt="Lotuspad's icon">
</p>

<h1 align="center">Lotus</h1>

<p align="center">
  <b>A declarative UI framework for Java 25, drawn on the GPU.</b><br>
  And <b>Lotuspad</b>, the coding-agent editor built with it.
</p>

<p align="center">
  <a href="https://github.com/lamtanloc512/lotus-ui/actions/workflows/ci.yml"><img src="https://github.com/lamtanloc512/lotus-ui/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <img src="https://img.shields.io/badge/Java-25-E76F00?logo=openjdk&logoColor=white" alt="Java 25">
  <img src="https://img.shields.io/badge/Skia-GPU-4285F4" alt="Skia on the GPU">
  <img src="https://img.shields.io/badge/macOS%20%C2%B7%20Windows%20%C2%B7%20Linux-lightgrey" alt="macOS, Windows, Linux">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-blue" alt="Apache-2.0"></a>
</p>

<p align="center">
  <a href="#lotuspad">Lotuspad</a> ·
  <a href="#install">Install</a> ·
  <a href="#the-lotus-framework">Framework</a> ·
  <a href="#architecture">Architecture</a> ·
  <a href="#how-it-works">How it works</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="https://lotus.auvyx.org/">Website</a> ·
  <a href="README.vi.md">Tiếng Việt</a>
</p>

![Lotuspad on macOS: the folder panel, a Java file in the editor and an agent session at the right](docs/images/mac-editor.webp)

## Lotuspad

**A code editor where the agent is the main view.** You ask; the agent plans, reads, edits and runs commands in
your folder. Every change shows up as a diff you can accept or reject hunk by hunk, and every request gets a
checkpoint you can rewind to. Next to it sits a real editor, with language servers, git, a terminal and the rest.
There is no Electron and no web view. Lotuspad is pure Java, drawn by Skia on the GPU, and runs in a native window.

<p align="center">
  <img src="docs/images/mac-git.webp" alt="The Git page, a terminal under the editor and the agent at the right" width="58%">
  <img src="docs/images/mac-review.webp" alt="Review changes: a session's diff with a line comment for the agent" width="40%">
</p>
<p align="center">
  <img src="docs/images/lotuspad-agent-dark.png" alt="The agent view: a plan, tool cards, two sub-agents, a diff and the session's changes" width="49%">
  <img src="docs/images/lotuspad-editor-light.png" alt="The editor on Retry.java in Light Modern, with diff bars, the folder tree's git colours and the conversation beside the code" width="49%">
</p>

| Area | What you get |
|---|---|
| 🤖 **Agent harness** | Plan, Ask, Edits and Auto modes, with approval cards and "always allow" rules per command, file glob, host or MCP tool. Checkpoints and rewind, with a three-way merge of your own edits. Review hunk by hunk. Also compaction, queued requests, sub-agents, slash commands, skills, hooks, MCP servers and `AGENTS.md`/`CLAUDE.md`. |
| 🔌 **Bring your own model** | The Anthropic API; **Claude Code** with your Claude plan; **Codex** with your ChatGPT plan; any OpenAI-compatible service (OpenRouter, OpenCode Zen, DeepSeek, Groq, Ollama, LM Studio). A model menu with search, recent models and effort levels, and a ring that shows how full the context window is. |
| ✍️ **Editor** | A rope buffer with no size limit. Multiple cursors, soft wrap, folding, minimap and split panes. Find and replace across the project, encodings, `.editorconfig`, format on save, autosave and hot exit. ⌘K inline edits and one-line edit prediction. |
| 🧠 **Code intelligence** | LSP: completion, hover, go to definition and its relatives, references, call hierarchy, rename, code actions, symbols, formatting, and ⌘-click on names. Library sources open read-only, decompiled when needed. Lotuspad fetches the Java, Scala and Kotlin servers itself and keeps them up to date. |
| 🌿 **Git** | Diff bars in the gutter, status in the tree, stage and discard by hunk, commit, branches and worktrees, blame on the caret's line, and permalinks. A whole session can be reviewed, committed and opened as a pull request. |
| 🖥️ **Terminal and tasks** | A terminal on a real pseudo-terminal (through Java's Foreign Function API, with no native code of our own). Tasks are read from `package.json`, Maven, Gradle, make, Cargo, Go and pytest. |
| 🎨 **Looks** | VS Code's Light and Dark Modern by default; also Light+, Dark+, Lotus Light, Lotus Dark, and any VS Code or TextMate theme you import. Contrast laws keep text at 4.5:1. |
| ⌨️ **Everywhere** | A command palette and a key map you can edit. The agent also runs from a terminal (`lotus-agent "fix the failing test"`), and `lotus-agent acp` serves editors that speak the Agent Client Protocol. |

More in [Lotuspad in detail](docs/guide/lotuspad.md).

## Install

0.1.7 is the newest release. Download the build for your machine from the
[releases page](https://github.com/lamtanloc512/lotus-ui/releases). Each build
carries its own Java runtime, so there is nothing else to install. Report what breaks in
[Issues](https://github.com/lamtanloc512/lotus-ui/issues).

| Platform | File | First launch |
|---|---|---|
| **macOS** 12+ (Apple silicon or Intel) | `Lotuspad-0.1.7-macos-arm64.zip` or `-macos-x64.zip` | Signed with Developer ID and notarized by Apple from 0.1.3: move it to Applications and open it. For 0.1.2 and older, which were not signed, run `xattr -dr com.apple.quarantine /Applications/Lotuspad.app` once. |
| **Linux** (x86_64 or aarch64, preview) | `Lotuspad-0.1.7-linux-x86_64.AppImage` or `-linux-aarch64.AppImage` | `chmod +x Lotuspad-*.AppImage`, then run it. Needs OpenGL and EGL, which any desktop has. `./Lotuspad-*.AppImage agent …` runs the agent. |
| **Windows** x64 (preview) | `Lotuspad-<version>-windows-x64-setup.exe`, or `-windows-x64.zip` to run from any folder | The installer is a setup wizard: it installs into Program Files (or, for you alone, into `%LOCALAPPDATA%\Programs`), with a Start menu entry and an uninstaller. Not signed yet, so SmartScreen asks once: *More info › Run anyway*. The terminal panel waits for ConPTY. |

Lotuspad follows the system's light or dark mode. `--dark` or `--light` overrides it.

From the next release Lotuspad is built from `lotus-studio`, Lotuspad rebuilt in layers ([ADR 0144](docs/adr/0144-lotuspad-built-from-lotus-studio.md)); the files keep their names, it installs over the old one, and `lotuspad [folder | file]` opens a folder or a file. The first implementation, `lotus-pad`, is deprecated.

<details>
<summary><b>Build from source</b></summary>

You need JDK 25 and Maven 3.9. On Linux, Skia also needs `libegl1`.

```bash
mvn -q -pl lotus-studio -am install -DskipTests
```

```bash
java --enable-native-access=ALL-UNNAMED -jar lotus-studio/target/quarkus-app/quarkus-run.jar .
```

To package it yourself, run one of these after that build:

```bash
lotus-studio/packaging/macos/build-app.sh arm64 target/dist   # or x64; on a Mac of that CPU only
```

```bash
lotus-studio/packaging/linux/build-appimage.sh target/dist     # on Linux; needs appimagetool
```

```bash
lotus-studio/packaging/windows/build-windows.sh target/dist    # on Windows, in Git Bash; needs Inno Setup 6
```

The [release workflow](.github/workflows/release.yml) builds all six files for every `v*` tag and signs and notarizes the macOS apps ([Releasing](CONTRIBUTING.md#releasing)).
</details>

## The Lotus framework

Lotus is what Lotuspad is made of, and you can build your own apps with it. **The UI is a pure function of state.**
A program is a model, a `view` that returns a tree of nodes, and an `update` that returns the next model and its
effects as data. Lotus lays the tree out with its own flexbox and draws it with Skia: on Metal, Direct3D 12 or
OpenGL in a window, or on the CPU when there is no window.

```java
record Model(int count) {}
sealed interface Msg permits Inc, Dec {}
record Inc() implements Msg {}
record Dec() implements Msg {}

static Next<Model, Msg> update(Model m, Msg msg) {
    return switch (msg) {
        case Inc _ -> Next.of(new Model(m.count() + 1));
        case Dec _ -> Next.of(new Model(m.count() - 1));
    };
}

static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}

static final Program<Model, Msg> COUNTER = Program.of(new Model(0), Counter::view, Counter::update);
```

Open it in a window, or drive it headless in a test. Both run the same loop:

```java
try (var text = SkiaText.inter()) {
    Desktop.run(COUNTER, WindowOptions.of("Counter", Size.of(400, 300)), text);
}
```

```java
var app = Headless.start(COUNTER, Size.of(400, 300));
app.press("+").frame();
// the laid-out tree as text (Snapshot.png gives the pixels)
assertThat(app.dump()).contains("text \"Count: 1\"");
```

<p align="center">
  <img src="docs/images/agent-panel-dark.png" alt="A sample agent panel built with lotus.kit, dark" width="49%">
  <img src="docs/images/agent-panel.png" alt="The same panel, light" width="49%">
</p>

**Why Lotus**

- **Pure core, small shell.** `update`, `view`, layout and hit testing are pure functions. Windows, fonts and the
  event loop are the only objects. Effects (`Cmd`) are values that the runtime runs inline or on virtual threads.
- **Tested like a library.** A headless host lets a test type, click, drag, wait for animations, and read the tree
  or the pixels. Every law has a jqwik property test: layout, styles as a monoid, the text model, the VT parser,
  diffs, codecs and more.
- **A real text stack.** A rope, multiple selections, IME composition, undo by delta, soft wrap and folding. It is
  the same editor node Lotuspad uses, with syntax colours from TextMate scopes and unhinted sub-pixel glyphs.
- **Motion built in.** Analytic springs (`lotus.motion`) drive hover, transitions, scrolling, and boxes entering
  and leaving. The runtime animates; views only state targets. Reduced motion is respected.
- **A design system included.** `lotus.kit` gives tokens, a type scale, controls that share one shape and one
  size table, Lucide icons, and looks read straight from VS Code theme files.
- **Plain Java 25.** JPMS modules, records, sealed types and pattern matching. No annotation processors, no
  reflection tricks and no preview features.

The [framework tour](docs/guide/framework.md) covers keyboard and focus, scrolling, motion, text, pictures,
terminals and the headless host.

## Architecture

```mermaid
flowchart BT
    motion["lotus.motion<br/>springs, tracks"]
    api["lotus.api<br/>Node, Style, Cmd, Program"]
    core["lotus.core<br/>layout, Interaction, headless, VT"]
    render["lotus.render<br/>Skia: text, paint, PNG"]
    kit["lotus.kit<br/>design system, looks"]
    a2ui["lotus.a2ui<br/>A2UI surfaces"]
    jwm["lotus.jwm<br/>windows, input, GPU layers"]
    desktop["lotus.desktop<br/>windows, GPU, screen readers"]
    process["lotus.process<br/>PTY and pipes"]
    git["lotus.git<br/>git as values"]
    agent["lotus.agent<br/>sessions, AgentScope, Codex, Claude Code"]
    pad["lotus.pad<br/>Lotuspad"]
    api --> motion
    core --> api
    kit --> api
    a2ui --> kit
    render --> core
    desktop --> render & jwm
    agent --> process
    pad --> desktop & kit & a2ui & agent & git & process
```

| Module | What it is |
|---|---|
| `lotus.api` | The public values: `Node`, `Ui`, `Style`, `Cmd`, `Program`, `Image`, `Cells`, `Cursor`. |
| `lotus.motion` | Analytic springs and tracks that keep position and velocity when retargeted. |
| `lotus.core` | Flexbox layout, hit test, tree dump, the Model-Update-View loop, the `Interaction` machine (pointer, focus, keys, text, scrolling, motion), the headless host, the accessibility tree, and a VT parser for terminals. It depends on `java.base` alone. |
| `lotus.render` | Skia through Skija: text, painting, cached pictures, PNG snapshots. |
| `lotus.kit` | The design system: theme tokens, type scale, components, Lucide icons, VS Code and TextMate themes. |
| `lotus.a2ui` | A2UI v0.9 surfaces as values, drawn with the kit: tables, charts, stats, inputs and buttons that an agent puts in its reply. It needs only `lotus.kit`. |
| `lotus.jwm` | Our copy of JWM 0.4.25: windows, input, the display link and the GPU layers. The macOS library is built from its sources on every Mac build. |
| `lotus.desktop` | Native windows on `lotus.jwm`, with Skia on Metal, Direct3D 12 or OpenGL, a render thread on macOS, the macOS menu bar, and the screen reader bridges (VoiceOver, Narrator, Orca) through AccessKit. |
| `lotus.process` | Processes on pseudo-terminals (FFM `posix_openpt` and `posix_spawn`) or on pipes. |
| `lotus.git` | The git command line, read through its machine formats: status, patches, gutter marks, blame. |
| `lotus.agent` | A pure session model and its codec; bridges to AgentScope, Codex and Claude Code; a CLI and an ACP server. |
| `lotus.pad` | Lotuspad. |

About 135,000 lines of Java (3,700 of them JWM's) and 90,000 lines of tests, in more than 500 test files.

## How it works

### One frame

A message never changes the screen directly. It goes into a queue, and the loop applies the queue between frames.
`update` returns the next state and its effects as data. The view is drawn again only when the state is a new
value. Layout reuses every box whose node is the same instance as in the last frame. Hit testing runs on the
placed tree before painting, so the hover and the pointer shape are right in the frame that shows them.

```mermaid
flowchart LR
    input["Input, timers,<br/>finished Cmds"] --> queue["Message queue"]
    queue --> update["update(state, msg)<br/>→ Next(state, Cmd)"]
    update -- "Cmd: inline or<br/>on a virtual thread" --> queue
    update --> same{"Same state<br/>instance?"}
    same -- yes --> skip["Draw nothing"]
    same -- no --> view["view(state, ui)<br/>→ Node tree"]
    view --> binds["Binds.resolve<br/>(keep unchanged parts)"]
    binds --> layout["Layout.measure<br/>(reuse the last Measured)"]
    layout --> placed["Interaction.placed<br/>(scroll as an offset)"]
    placed --> hit["Hit test, cursor,<br/>access tree"]
    hit --> paint["Painter → Skia"]
```

### Parts that are drawn again only when they change

A long session must not cost more per frame than a short one. Three things keep the cost flat:

- `ui.bind(value, render)` and `ui.split(items, key, …)` draw a part again only when the slice of the model it reads
  changes. Otherwise they hand back the same node instance (ADR 0078).
- The layout takes over the size and place of every node it has already measured (ADR 0059).
- A windowed column measures every keyed child but places only the ones near the view. Scrolling past them lays the
  tree out again without running the view (ADR 0061).

```mermaid
flowchart TB
    state["New state"] --> bind{"Did what this<br/>bind reads change?"}
    bind -- no --> reuse["Same Node instance"]
    bind -- yes --> render["render(value)<br/>→ new Node"]
    reuse --> measured{"Same instance<br/>as last frame?"}
    render --> measured
    measured -- yes --> keep["Keep its measured box"]
    measured -- no --> measure["Measure this box"]
    keep --> window["Windowed column:<br/>place only the rows near the view"]
    measure --> window
```

### Drawing on macOS

The UI thread records each frame as a Skia `Picture` and never waits for the GPU. A render thread replays the newest
picture into a Metal drawable and presents it. If two pictures arrive before it is free, the older one is dropped.
While the user resizes the window, the frame is drawn on the UI thread, inside the window's own transaction, so the
content stays attached to the window's edges (ADR 0070).

```mermaid
sequenceDiagram
    participant UI as UI thread
    participant P as Presenter (one slot, newest wins)
    participant R as lotus-render thread
    participant GPU as Metal
    UI->>UI: update, view, layout
    UI->>P: record the frame as a Picture
    Note over UI: goes on with the next input at once
    P-->>R: newest picture
    R->>GPU: replay into a drawable
    GPU-->>R: present on the next refresh
    Note over UI,GPU: during a live resize the UI thread draws itself (MetalLayer)
```

### Agents and sessions

Every backend speaks through one port and turns what it hears into `AgentEvent`s. A pure reducer folds the events
into a `Session`, which the view draws. Sessions are written to disk as appended blocks: the whole session once per
run, then only what changed at each save. A session also keeps the id that its backend knows the conversation by, so
it resumes the backend's own conversation after a restart instead of telling the conversation again (ADR 0068).

```mermaid
flowchart LR
    composer["Composer"] --> port["AgentPort"]
    port --> scope["AgentScope HarnessAgent<br/>Anthropic API,<br/>OpenAI-compatible services"]
    port --> codex["Codex app-server<br/>(JSON-RPC)"]
    port --> claude["Claude Code<br/>(stream-json, control requests)"]
    scope & codex & claude --> events["AgentEvent stream"]
    events --> session["Session<br/>(pure reducer)"]
    session --> view["Transcript, approvals,<br/>diffs, review"]
    session --> codec["SessionCodec.append"]
    codec --> disk[("~/.lotuspad sessions<br/>block per save")]
    crew["CrewServer<br/>(loopback MCP)"] -. "spawn_session,<br/>message_session" .-> port
```

### The terminal

A shell runs on a real pseudo-terminal, opened through Java's Foreign Function API with no native code of our own.
Its output is parsed off the UI thread into an immutable screen, and the view shows it as a grid of cells. The
buffer between the two is bounded, so a command that prints without end cannot fill the memory (ADR 0019).

```mermaid
flowchart LR
    shell["Shell or task"] <--> pty["PtyProcesses<br/>posix_openpt, posix_spawn (FFM)"]
    pty -- bytes --> feed["TermFeed<br/>bounded buffer, parser thread"]
    feed --> vt["VtParser → Screen<br/>(pure)"]
    vt --> cells["Cells"] --> grid["Node.Grid"] --> paint["Painter"]
    keys["Keys"] --> termkeys["TermKeys"] --> pty
```

### Screen readers

Roles, names and states are data on the boxes. Each placed frame gives a pure accessibility tree, reused by
identity like the layout. A bridge turns it into AccessKit updates for VoiceOver, Narrator or Orca, and builds
nothing until a reader listens. What a reader asks for comes back as an `Interaction.Read` event that sends the
same message a press or a key would (ADR 0073).

```mermaid
flowchart LR
    placed["Placed frame"] --> tree["AccessTree<br/>(pure, reused by identity)"]
    tree --> update["AccessUpdate"] --> kit["AccessKit (FFM)"]
    kit --> mac["macOS<br/>VoiceOver"]
    kit --> win["Windows<br/>UI Automation"]
    kit --> linux["Linux<br/>AT-SPI"]
    mac & win & linux -. "reader action" .-> read["Interaction.Read"]
    read --> msg["The message a press<br/>or key sends"]
```

### Interfaces the agent draws

An agent can answer with an ` ```a2ui ` block (A2UI v0.9). `lotus.a2ui` folds its messages into a `Surface` and
draws it with the kit's components: tables, charts, stats, inputs and buttons, already while the block is being
written. A button's action becomes the next request to the agent (ADR 0075).

```mermaid
flowchart LR
    reply["Agent reply<br/>with an a2ui block"] --> fold["Surface<br/>(messages folded, data by JSON pointer)"]
    fold --> view["SurfaceView<br/>(lotus.kit)"]
    view --> user["User fills inputs,<br/>presses a button"]
    user --> signal["Signal"] --> request["GenUi.request"]
    request --> next["Next request<br/>to the agent"]
    next -.-> reply
```

## Status

Lotus and Lotuspad are young (0.1.7), and the APIs will still change. Lotuspad is built on macOS first.
The Linux build runs (checked in a real X window); Linux and Windows are previews.

Next: ConPTY for the terminal on Windows, signed builds, and drawing that never waits for the
program (ADR 0072). The research notes behind each part are in [`docs/research`](docs/research).

## Documentation

- [The framework tour](docs/guide/framework.md): views, keys, focus, scrolling, motion, text, the headless host.
- [Lotuspad in detail](docs/guide/lotuspad.md): every feature and where it lives.
- [Research notes](docs/research): the agent harness, the Claude Code and Codex backends, git, PTY, the text
  model, themes.
- [Design skills](.claude/skills): the rules the code follows, distilled from *Effective Java* and *Functional
  Programming in Scala* and written for people and coding agents alike.

Every document has a Vietnamese copy beside it (`*.vi.md`).

## Contributing

Issues and pull requests are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to build, test and send a
change. To report a vulnerability, and for what the agent may do on your computer, see [SECURITY.md](SECURITY.md).

## Inspiration

Lotus's runtime model learned from two Rust projects.
[GPUI](https://www.gpui.rs), the UI framework of the [Zed](https://zed.dev) editor, shaped keyboard dispatch
through key contexts and actions, focus as a value, hit testing between layout and paint, and the layout cache.
[Rune](https://github.com/anomalyco/rune) shaped views as plain functions over a keyed tree, handlers queued
between frames, animation by spring tracks that never run views again, explicit state machines, and a headless
host first. Lotuspad's editor follows Zed in places: the groups and order of the text menu, several key bindings,
language servers that it fetches and manages itself, and blame beside the caret.
[Laminar](https://laminar.dev), a Scala.js UI library, and its streams library Airstream shaped binds and splits: parts
drawn again only when what they read changes, and children kept by key while their items stay the same. Thank you to
all three teams.

## Built with

[Skia](https://skia.org) through [Skija](https://github.com/HumbleUI/Skija) ·
[JWM](https://github.com/HumbleUI/JWM) · [AgentScope Java](https://github.com/agentscope-ai/agentscope-java) ·
[LSP4J](https://github.com/eclipse-lsp4j/lsp4j) · [jqwik](https://jqwik.net) ·
[Lucide](https://lucide.dev) icons · VS Code's default themes. The licences of everything bundled are in
[NOTICE](NOTICE).

## Licence

[Apache License 2.0](LICENSE). Copyright 2026 lamtanloc512 and the Lotus contributors.
