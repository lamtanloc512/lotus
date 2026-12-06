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
  <a href="#documentation">Docs</a> ·
  <a href="https://lotus.auvyx.org/">Website</a> ·
  <a href="README.vi.md">Tiếng Việt</a>
</p>

![Lotuspad: an agent at work, with its plan, tool cards, two sub-agents, a diff and the session's changes](docs/images/lotuspad-agent-dark.png)

## Lotuspad

**A code editor where the agent is the main view.** You ask; the agent plans, reads, edits and runs commands in
your folder. Every change shows up as a diff you can accept or reject hunk by hunk, and every request gets a
checkpoint you can rewind to. Next to it sits a real editor, with language servers, git, a terminal and the rest.
There is no Electron and no web view. Lotuspad is pure Java, drawn by Skia on the GPU, and runs in a native window.

<p align="center">
  <img src="docs/images/lotuspad-editor-dark.png" alt="The editor on Retry.java with the folder tree, diff bars and the conversation beside the code" width="49%">
  <img src="docs/images/lotuspad-agent-light.png" alt="The agent view in Light Modern" width="49%">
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

Lotuspad is in public beta; 0.1.2 is the newest beta. Download the build for your machine from the
[newest release](https://github.com/lamtanloc512/lotus-ui/releases) (a beta is marked *Pre-release* on GitHub). Each build
carries its own Java runtime, so there is nothing else to install. Report what breaks in
[Issues](https://github.com/lamtanloc512/lotus-ui/issues).

| Platform | File | First launch |
|---|---|---|
| **macOS** 12+ (Apple silicon or Intel) | `Lotuspad-0.1.2-macos-arm64.zip` or `-macos-x64.zip` | Not signed yet. Move it to Applications, then run `xattr -dr com.apple.quarantine /Applications/Lotuspad.app` once. |
| **Linux** (x86_64 or aarch64) | `Lotuspad-0.1.2-linux-x86_64.AppImage` or `-linux-aarch64.AppImage` | `chmod +x Lotuspad-*.AppImage`, then run it. Needs OpenGL and EGL, which any desktop has. `./Lotuspad-*.AppImage agent …` runs the agent. |
| **Windows** x64 (preview) | `Lotuspad-0.1.2-windows-x64.zip` | Unzip it and run `Lotuspad.exe`. SmartScreen asks once: *More info › Run anyway*. The terminal panel waits for ConPTY. |

Lotuspad follows the system's light or dark mode. `--dark` or `--light` overrides it.

<details>
<summary><b>Build from source</b></summary>

You need JDK 25 and Maven 3.9. On Linux, Skia also needs `libegl1`.

```bash
mvn -q install -DskipTests
```

```bash
mvn -q -pl lotus-pad dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

```bash
java --enable-native-access=ALL-UNNAMED -cp "lotus-pad/target/classes:$(cat lotus-pad/target/cp.txt)" lotus.pad.Lotuspad .
```

To package it yourself, run one of these after `mvn -q install -DskipTests`:

```bash
lotus-pad/packaging/macos/build-app.sh arm64 target/dist      # or x64; on a Mac of that CPU it gets its AOT cache
```

```bash
lotus-pad/packaging/linux/build-appimage.sh target/dist        # on Linux; needs appimagetool
```

```bash
lotus-pad/packaging/windows/build-windows.sh target/dist       # on Windows, in Git Bash
```

The [release workflow](.github/workflows/release.yml) builds all five files for every `v*` tag.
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
    desktop["lotus.desktop<br/>JWM windows, GPU"]
    process["lotus.process<br/>PTY and pipes"]
    git["lotus.git<br/>git as values"]
    agent["lotus.agent<br/>sessions, AgentScope, Codex, Claude Code"]
    pad["lotus.pad<br/>Lotuspad"]
    api --> motion
    core --> api
    kit --> api
    render --> core
    desktop --> render
    agent --> process
    pad --> desktop & kit & agent & git & process
```

| Module | What it is |
|---|---|
| `lotus.api` | The public values: `Node`, `Ui`, `Style`, `Cmd`, `Program`, `Image`, `Cells`, `Cursor`. |
| `lotus.motion` | Analytic springs and tracks that keep position and velocity when retargeted. |
| `lotus.core` | Flexbox layout, hit test, tree dump, the Model-Update-View loop, the `Interaction` machine (pointer, focus, keys, text, scrolling, motion), the headless host, and a VT parser for terminals. It depends on `java.base` alone. |
| `lotus.render` | Skia through Skija: text, painting, cached pictures, PNG snapshots. |
| `lotus.kit` | The design system: theme tokens, type scale, components, Lucide icons, VS Code and TextMate themes. |
| `lotus.desktop` | Native windows through JWM, with Skia on Metal, Direct3D 12 or OpenGL, and the macOS menu bar. |
| `lotus.process` | Processes on pseudo-terminals (FFM `posix_openpt` and `posix_spawn`) or on pipes. |
| `lotus.git` | The git command line, read through its machine formats: status, patches, gutter marks, blame. |
| `lotus.agent` | A pure session model and its codec; bridges to AgentScope, Codex and Claude Code; a CLI and an ACP server. |
| `lotus.pad` | Lotuspad. |

About 72,000 lines of Java and 48,000 lines of tests, in more than 250 test files.

## Status

Lotus and Lotuspad are young (version 0.1), and the APIs will still change. Lotuspad is built on macOS first.
The Linux build runs (checked in a real X window). The Windows build is a preview.

Next: ConPTY for the terminal on Windows, accessibility, a keyed diff for the view tree, inlay hints and semantic
tokens, and signed builds. The research notes behind each part are in [`docs/research`](docs/research).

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
