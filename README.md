# lotus-ui

A declarative, GPU-rendered, cross-platform UI framework written in Java 25.

[Đọc bằng tiếng Việt](README.vi.md)

![Agent panel in the Auvyx light theme, rendered headlessly](docs/images/agent-panel.png)

<p align="center"><img src="docs/images/agent-panel-dark.png" alt="The same panel in the Auvyx dark theme" width="49%"> <img src="docs/images/counter.png" alt="Counter card" width="49%"></p>

Rendered without a window by [`Gallery`](lotus-examples/src/main/java/lotus/examples/Gallery.java) (Skia on the CPU, 2x) in the **Auvyx design system** (`lotus.kit`): the Auvyx components' default tokens, light and dark, set in the operating system's own fonts: San Francisco on macOS, Segoe UI on Windows, the desktop's font on Linux (these images come from a Linux container, so Inter), and for code each platform's monospaced font (SF Mono, Cascadia Mono or Consolas, the desktop's `monospace`; DejaVu Sans Mono here). Families are stacks like CSS `font-family`, so code falls back only to other monospaced fonts. The views hold no colour or size of their own; the dark panel is the same code with `Theme.dark()`. Fonts are part of the theme: `Theme.light().withFonts(Fonts.auvyx())` uses the bundled Auvyx faces Recursive, Cascadia Code and Bricolage Grotesque instead ([example](docs/images/agent-panel-auvyx-fonts.png)). Text sits on CSS baselines (half-leading), so labels are centred in their buttons as in a browser.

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

## Try it headless

```java
var app = Headless.start(COUNTER, Size.of(400, 300));
app.press("+").frame();
System.out.print(app.dump());
```
```
column [0,0 400x300] padding=16 gap=8
  text "Count: 1" [16,16 368x30] size=24
  row [16,54 368x17.5] gap=8
    row [16,54 7x17.5] onPress=Dec[]
      text "-" [16,54 7x17.5]
    row [31,54 7x17.5] onPress=Inc[]
      text "+" [31,54 7x17.5]
```

Build: `JAVA_HOME=/opt/jdk-25 mvn -q verify` (JDK 25, Maven 3.9).

## Run it in a window

```java
try (var text = SkiaText.inter()) {
    Desktop.run(COUNTER, WindowOptions.of("Counter", Size.of(400, 300)), text);
}
```

<p align="center"><img src="docs/images/desktop-agents-dark.png" alt="The agent panel in a real window after clicking search-latency and Stop" width="70%"> <img src="docs/images/desktop-counter.png" alt="The counter in a real window after four clicks" width="28%"></p>

Screenshots of real windows (JWM, Skia on OpenGL, under Xvfb), taken after real clicks: the worktree selected and stopped, the counter at 2 after three "More" and one "Less". A press dragged from one button and released on another does nothing, as on every desktop. The window host runs the same loop and pointer machine as the headless one, and draws only when something changed.

## Keyboard and focus

```java
ui.column(
    ui.input(model.draft(), "Ask something…", Draft::new).autofocus(true),
    ui.button("Send", new Send())
).onKey("enter", new Send()).onKey("mod-k", new OpenSearch());   // mod: ⌘ on macOS, Ctrl elsewhere
```

<p align="center"><img src="docs/images/agent-panel-typing.png" alt="The composer focused, with a word selected" width="49%"> <img src="docs/images/desktop-typing.png" alt="A real window after typing a message and pressing Enter; the agent answered" width="49%"></p>

The composer has focus when the window opens; Enter sends, and the agent's answer arrives a moment later from a background command. Text fields are controlled (the value lives in the model) while the runtime owns the caret, the selection and input-method composition, so Vietnamese Telex and other IMEs work. Editing keys follow the platform: ⌥← and ⌥⌫ by word, ⌘← and ⌘⌫ to the line's edge, ⌘A ⌘C ⌘X ⌘V on macOS, the Ctrl equivalents elsewhere. Tab and Shift+Tab walk every field and button, with the Auvyx focus ring. Bindings bubble from the focused node to the root, and the deepest one wins. The same script runs headless:

```java
var app = Headless.start(program, Size.of(1200, 780), text, Platform.MAC);
app.type("Run the auth suite").key("alt-shift-left").key("mod-x").key("enter").settle();
```

The left image is from `Gallery`. The right one is a real window under Xvfb after `xdotool type` and Return.

## Scrolling

```java
ui.column(ui.each(lines, Line::id, this::line)).grow(1).scrollY(ScrollAnchor.END)   // a chat
```

<p align="center"><img src="docs/images/agent-panel-sent.png" alt="A chat that overflowed, scrolled to its newest line, with a thin scrollbar" width="70%"></p>

A column with `scrollY` scrolls when its content is taller than it (give it `grow` or a height). The offset belongs to the runtime, so scrolling never re-runs `view`. The wheel or trackpad scrolls the innermost box under the pointer; ↑ ↓ Page Up, Page Down, Home and End scroll too when no field or binding takes them; Tab scrolls whatever it focuses into view. `ScrollAnchor.END` makes a chat open at its newest line and follow new ones while you are at the bottom; once you scroll up to read, new lines leave the view alone. Headless: `app.scroll(x, y, dy)`, and the dump shows `scroll /2/2 118.89/118.89`.

## Motion

```java
k.button("Send", new Send())                      // the kit's buttons fade on hover:
// .hover(Style.empty().background(primary.withAlpha(0.9))).transition(Kit.COLORS)
new Track(0, 100, 0, now, Spring.smooth()).value(now + 0.1)   // lotus.motion: exact at any moment
```

`lotus.motion` holds analytic springs: `Spring(duration, bounce)` (SwiftUI's terms) and `Track`, which gives the exact position and velocity at any moment and keeps both when retargeted, so a change of mind mid-animation never jumps. Views only state targets. The runtime animates hover styles and colour changes on boxes with `transition(spring)` (in OKLab, so fades look even), scrolls smoothly for keys, Tab and chats following new lines (the wheel and trackpad stay direct), blinks the caret, and on macOS fades scrollbars out after scrolling. Nothing animates when it first appears; `-Dlotus.reduceMotion=true` turns motion off. The window draws only while something moves, then sleeps until the next blink. Headless time is virtual: `app.hover(x, y).advance(Duration.ofMillis(100))`, `app.idle()`.

## Lotuspad

<p align="center"><img src="docs/images/lotuspad-agent.png" alt="Lotuspad’s Agent view: session tabs, the conversation, and the session in numbers on the right" width="49%"> <img src="docs/images/lotuspad-agent-diff.png" alt="The Editor view with the conversation beside the code, dark theme" width="49%"></p>

<p align="center"><img src="docs/images/lotuspad.png" alt="Lotuspad with its own title bar of buttons and tab pills, a Java file with syntax colours and indent guides" width="49%"> <img src="docs/images/lotuspad-dark.png" alt="Lotuspad with VS Code's Monokai theme imported" width="49%"></p>

A coding-agent harness and a Notepad++-style editor built with lotus-ui ([`lotus-pad`](lotus-pad/src/main/java/lotus/pad)). Its Agent view runs a coding agent on the open folder, built on [AgentScope Java](https://github.com/agentscope-ai/agentscope-java)'s `ReActAgent` (module [`lotus-agent`](lotus-agent)): you write a request, the agent reads, searches, edits files and runs commands there, and every tool call shows as a card. Given a link, it reads the page with `web_fetch` (http and https only; HTML comes back as readable text, JSON, XML and plain text as they are, other types are refused; one GET with no cookies or login, redirects followed by the tool itself, at most 5, only within the approved host and port or from http to https on it and never to a local or private address: a redirect to another host is reported to the agent, which must fetch it with its own call that you approve, 2 MB read at most, one time limit for the whole call, 20,000 characters returned unless it asks for up to 100,000). Before an edit, a command or a fetch it stops on an approval card with a preview (the diff of the edit, the command line, the whole address) and Allow and Deny; the mode (Ask, Edits, Plan, Auto) says what it may do alone, and Stop (⌘.) ends a run. A fetch sends the address off the machine, so it runs without asking only in Auto mode: Edits mode and the list of allowed commands do not cover it, and Plan mode refuses it. Sessions open as tabs in the title bar; the clock beside them lists every session, newest first, with its project, and reopens one whose tab was closed. The side panel (⌘B) holds the projects: every folder opened, kept across launches, each with its git branch, and a repository's other worktrees under it (from `git worktree list`); a folder without git shows as a plain folder. A click on a project or a worktree makes it the folder the editor and new sessions work in, while a session that has started keeps working in its own folder; its menu reveals it, opens a terminal there, copies its path or takes it off the list. Under the projects are the files the current session changed, with `+n −m`; a changed file opens as a diff in a dialog, any file the agent touched opens there too, and Open in Editor takes it to a tab. Paste an Anthropic API key in the card it shows the first time (saved in `~/.lotuspad/agent.properties`), or set `ANTHROPIC_API_KEY`, or press Sign in with Anthropic to use an Anthropic Console account instead of a key: it runs Anthropic's [`ant`](https://github.com/anthropics/anthropic-cli) command line (`brew install anthropics/tap/ant`), whose `ant auth login` opens the browser, and each call then takes a short-lived token from `ant auth print-credentials`; usage is billed to that account's API usage, not to a Claude subscription. Or press Use Codex with ChatGPT to run the agent on OpenAI's [Codex](https://github.com/openai/codex) command line (`npm install -g @openai/codex`): Codex signs in by itself with your ChatGPT plan (`codex login` opens the browser), so Lotuspad never holds that account's credentials, and each request runs `codex exec --json` in the folder, resuming the session's thread, with its messages, commands and file changes (as diffs) in the transcript. Codex does not stop to ask in this mode: Ask and Plan run read-only, Edits may change the folder, Auto may also use the network. Other providers are set in that file.

<p align="center"><img src="docs/images/lotuspad-lsp.png" alt="Lotuspad completing Python with pyright: problems underlined and counted in the status bar" width="70%"></p>

<p align="center"><img src="docs/images/lotuspad-settings.png" alt="Lotuspad’s settings: the Agent section with commands allowed without asking" width="70%"></p>

Over the conversation a header names the folder and the session and shows the context used. The right-hand panel (⌥⌘B, or the button at the title bar's right) shows the session in numbers (model and effort, context limit and use, output tokens, messages, tool calls, files changed) or its changes in the Agent view, and the conversation with its composer beside the code in the Editor view; drag its edge to resize it, and well past its least width it closes (the same drag can open it again). What went wrong or finished shows as a notification in the corner, with a button when there is something to do ("Set up a model first" opens Settings); information and success go after four seconds, warnings after eight, errors stay until closed. Settings > Appearance also sets the workbench font (the system's or Auvyx) and its size. The window is a grey shell holding the title bar and the sidebar, with the content in a rounded panel inside it; drag the edge between them to resize the sidebar (the width is kept); dragged well below its least width it closes too. The composer is built like Claude's: the request takes many lines (Enter sends, Shift+Enter breaks the line, and `- ` or `1. ` lists go on by themselves, drawn as bullets in the conversation), and under it are "+" (add files or a folder, mentioned as `@path`), the mode with what each allows, the model (Opus, Sonnet or Haiku 5.5) with its effort (Low, Medium, High or Extra high: Claude's `output_config.effort` with adaptive thinking, or OpenAI's reasoning effort), a ring showing how full the context window is (click it for the numbers), and send or stop. Settings (⌘, or the gear) has four sections: Model (provider: Anthropic or any OpenAI-compatible service, API key shown masked, model name, address), Agent (the mode new sessions start in; commands that run without asking, such as `mvn test` or `git *`, where a chain runs only if every part is listed; reading instructions (your `~/.lotuspad/AGENTS.md`, then the folder's `AGENTS.md`, or its `CLAUDE.md` when there is none); steps per request), Appearance (System, Light or Dark at once; code size; syntax colours) and Editor (indent for new files, line numbers, indent guides, closing brackets and quotes). They are kept in `~/.lotuspad/settings.properties`. Research and design: [docs/research/agent-harness.md](docs/research/agent-harness.md).

The Editor view (⇧⌘E; ⇧⌘A goes back) is the editor. On macOS it draws its own title bar, as Safari and the Claude app do: the window buttons, then buttons for the folder panel, quick open and Open Folder, the tabs as pills and a + for a new file, and the empty part drags the window. It has a real menu bar (File, Edit, Find, View, Window), Lucide icons for folders and file types, and it opens the folder used last time with no question at launch (⌘O for another, in the system's folder dialog). It has a folder panel that follows the disk (new, deleted and changed files show up by themselves, and an open file without unsaved changes reloads), tabs (one click on a file opens it in an italic preview tab that the next click reuses; a double click on the file or the tab, or an edit, keeps it), menus on a right click (on a file or folder: open, ask the agent about it, reveal in the Finder, copy its path, new file, move to the Trash; on a tab: close others, close to the right, keep open; on the text: cut, copy, paste; on a session: delete), ⌘P to open a file by a few of its letters, ⌘F find and replace with every match highlighted, ⌘S save (⇧⌘S save as; files keep their CRLF line ends), ⌘N, ⌘W (twice to discard unsaved changes), ⌘1–9 and ⌃Tab for tabs, ⌘B for the panel, and a status bar with line, column, selection, language, encoding and line ends. Pictures open in a tab too: a PNG, JPEG, GIF (its first frame), WebP or BMP, told by its first bytes and not its name (an SVG is text and opens as text), fitted in the tab when larger and at its own size when smaller, over a grey that shows its transparent parts, with its size in pixels, format and size on disk in the status bar; it reloads when the file changes, and text commands (save, find, go to line, format) leave it alone. Pictures over 64 MB or 50 million pixels, text over 16 MB, and files that are neither (an archive, a font, a PDF) open a tab that says what Lotuspad cannot show and offers Open with Default App and Reveal in Finder; only a file that cannot be read at all raises an error. The text is `ui.editor`: it draws only the lines on screen, with line numbers, undo (⌘Z, ⇧⌘Z), Tab and ⇧Tab over selected lines, and the macOS caret keys. Indentation: each file opens with the unit it already uses (tabs, or 2, 4 or 8 spaces, read from its lines; new files take 4 spaces), shown in the status bar, where a click changes it; Enter keeps the indent and adds a level after `{`, `(` or `[` (and `:` in Python and YAML), Enter between `{}` puts the `}` on its own line, a closer typed on an empty line steps back a level, Backspace in an indent of spaces deletes a whole level, and guides mark each level, on through blank lines. Brackets and quotes close as you type: `(`, `[`, `{` and the quotes of the file's language add their closer when what follows is a space, the end of the line or a closer (a quote also needs a character that is not a letter or digit before it, so apostrophes stay), typing the closer steps over it, a typed opener over a selection wraps it, and Backspace between an empty pair deletes both; Settings > Editor turns it off. With the caret touching a bracket (after it, or else before it), that bracket and its partner are shaded, and ⌃M on macOS (Ctrl+Shift+\ on Windows and Linux) moves the caret to the partner; it counts brackets of the same kind and looks 100,000 characters each way, and does not know strings or comments. ⌘/ (Ctrl+/) comments out the lines the selection touches, or takes the comment off when they all have it: `//` for Java, Kotlin, Scala, JavaScript, TypeScript, C, C++, Rust, Go and Swift, `#` for Python, shell, YAML, TOML and the config formats, and a pair around the lines for CSS (`/* */`), HTML, XML and Markdown (`<!-- -->`); JSON and plain text have no comments, so the key does nothing there. Blank lines are left alone, the tokens line up at the smallest indent, and one undo takes it back. Syntax colours for Java, Kotlin, Scala, JavaScript, TypeScript, C, C++, Rust, Go, Swift, CSS, Python, shell, YAML, TOML, JSON, Markdown and XML/HTML, named with TextMate scopes and coloured by a syntax theme: by default the Auvyx one from the theme's tokens, so both themes work, or any TextMate `.tmTheme` or VS Code theme `.json` (open the theme file and press ⇧⌘T, or start with `--syntax file`), with its colours, bold, italics and editor background; double-click selects a word and triple-click a line; replace can be undone; ⌘Q and the close button ask before losing unsaved files. Code intelligence comes from the language servers installed on the Mac, through the Language Server Protocol ([LSP4J](https://github.com/eclipse-lsp4j/lsp4j)): pyright (or basedpyright, pylsp) for Python, typescript-language-server for JavaScript and TypeScript, jdtls for Java, rust-analyzer, gopls, clangd for C, C++ and Objective-C, kotlin-language-server, sourcekit-lsp, metals, and the vscode-langservers-extracted servers for CSS, HTML and JSON, found on the login shell's `PATH` and started when a file of their language opens. Problems are underlined (red errors, amber warnings) and counted in the status bar, where a click lists them (⇧⌘M); completions open as you type a name or a `.` (⌃Space asks), chosen with ↑↓ and Enter or Tab; resting the pointer on a name shows its signature, documentation and problems; F12 goes to the definition, in another file if need be; ⇧F12 lists the references, each with its line; ⌘F12 goes to the implementation and ⌥F12 to the type definition; holding ⌘ (Ctrl on Windows and Linux) and clicking a name goes to its definition too, and the name is underlined, with a pointing hand, while the key is held (⌃-click on macOS stays the context menu); ⇧⌘O lists the symbols of the file, from the server's outline (typing filters and ranks them, ↑↓ choose, Enter or a click jumps there and ⌃- comes back); ⌘T searches the symbols of the whole project: the servers match the text, asked once typing rests, and each row shows its file; ⇧⌘Space shows the signature of the call the caret is in; the other uses of the symbol under the caret are shaded (Find's marks replace them while its panel is open); ⌃- goes back to where you were and ⌃⇧- forward again; ⇧⌥F formats the file; ⇧F6 (or Rename Symbol… on the right-click menu) renames the symbol at the caret: a bar above the editor holds its name, which comes from the server's own check when it has one (it may say the place cannot be renamed), else from the word at the caret; Enter asks the server, whose edits change every file they touch: files open in tabs change in memory (edited, not saved; one undo step) and the others are written on disk with nothing changed but the edited places (line ends, mixed ones too, and a byte order mark stay as they are; a file that is not UTF-8 is named and left alone; an open document gets LF line ends in what the server inserts), and the servers are told which files were written, with one notification that counts the places and files (an edit that creates, renames or deletes files or overlaps itself is refused whole, and an answer for text that changed meanwhile is dropped); ⌥Enter (or Quick Fix… on the right-click menu) asks the server what it offers at the caret or over the selection, telling it the problems there, and lists the answers at the caret, quick fixes first, chosen with ↑↓ and Enter, Tab or a click: an action's edit applies as a rename's does, an action the server listed without an edit is resolved first, and its command, if it has one, goes to the server after the edit (a server may also ask the editor for edits while it runs a command: they apply the same way, unless they are for an older version of a document than the one the server was last sent, in which case they are refused; a command the server never listed is not sent). A minimap at the editor's right shows the whole file in small, marks the part on screen, and scrolls with a click (the band centres on it) or a drag (the band moves with the pointer, also beyond the strip, until the button comes up). Git shows beside the text: a thin bar in the gutter on every line that differs from the file's version in HEAD (green for added lines, blue for changed ones, a small red mark where lines were removed), which follows typing at once and is made exact when typing pauses, in this process, without asking git again; a file git does not know yet shows every line as added, and a file outside a repository, a binary or a very large one shows nothing and raises no error. In the folder panel names are tinted by the status of the repository the open folder is in (modified, added or untracked, conflicted, deleted, ignored dimmed), a folder by what is changed inside it; one `git status` per repository, never one per file, at most one at a time, read again when the folder changes, after a save and when git's own folder changes (a commit, a checkout or staging). Git is the command line found the way the language servers are, from the login shell's `PATH`. The bars are `editor.gutterMarks(...)`, a general feature of the editor node (also ticks in the minimap). Run it with `lotus.pad.Lotuspad [folder] [--dark] [--syntax theme]` (see CLAUDE.md), or build `Lotuspad.app` for macOS, with its own Java runtime and icon, with `lotus-pad/packaging/macos/build-app.sh arm64` (or `x64`). Not yet: word wrap, native open and save dialogs.

Highlighting is `editor.highlight(highlighter)`: a `Highlighter` colours one line at a time from the state the line starts in (inside a block comment, a text block...). The runtime remembers each line's start state and, after an edit, highlights again only from the changed line to the bottom of the screen; a property test checks this always equals highlighting the whole file. Colours come from `SyntaxTheme` in `lotus.kit`: `SyntaxTheme.parse(file)` reads `.tmTheme` property lists and VS Code JSON (comments and trailing commas allowed), and `style(root, scope)` matches selectors as TextMate does (dotted prefixes, `source.python string` context, `a - b` exclusion, the most specific rule per property, the later rule on a tie). Property tests write random themes in both formats and read them back unchanged.

Icons are `ui.icon(Icons.FOLDER)`: a `Node.Graphic` holding vector line icons (`lotus.api.Icon`, SVG paths stroked with round ends), sized and coloured by style; `lotus.kit.Icons` holds a set from Lucide, the icons the Auvyx and shadcn/ui components use (ISC, see `lotus-kit/NOTICE`). Pictures are `ui.picture(image)`: a `Node.Picture` showing a `lotus.api.Image` (a PNG, JPEG, GIF, WebP or BMP file's bytes, whose format and size `Image.of` reads from the header without decoding), sized like CSS `<img>` (its pixel size, scaled down to the width it gets; one side set, the other keeps the proportions) and drawn inside its box, centred, as large as fits or (`fit(SCALE_DOWN)`) no larger than it is; the renderer decodes it once and frees it when the program drops it (see `docs/research/pictures.md`). Boxes take double clicks (`onDoublePress`), menus on a right click or a Control-click (`onContextMenu`, given an `Anchor`: the point and the window's size) and presses that type a keystroke for the focused field (`pressKeys("mod-c")`, for a menu's Cut, Copy and Paste); `Kit.contextMenu(anchor, close, entries)` draws a menu from `MenuEntry` data, opening the other way near the window's edges. A rounded box can clip its children (`clip()`), and borders draw over children, so a dialog keeps its corners. An editor can be a chat box: `onSubmit(msg)` sends on Enter (Shift+Enter breaks the line) and `lists(true)` continues `- ` and `1. ` items. A window can leave its title bar to the program (`WindowOptions.titlebar(DRAWN)`): on macOS the content reaches the top edge under the window buttons, and a box marked `dragWindow()` moves the window from its empty parts and zooms it on a double click. `WindowOptions.menus(...)` fills the macOS menu bar; each `Menu.item(label, keystroke)` presses its keystroke, so it does what the shortcut does and shows it. Both talk to AppKit through Java's Foreign Function API.

Text is drawn without hinting, at sub-pixel positions, as macOS draws it: glyphs keep their designed shapes instead of being snapped to the pixel grid. Skia's paragraph engine always hints, so `SkiaText` keeps it for line breaking and measuring, then shapes each line again with an unhinted font and draws the glyph runs; a test checks that with the paragraph's own hinting this path draws exactly the paragraph's pixels (fallback fonts, letter spacing, bold and italic runs, wrapped lines, ellipsis).

## Status

`lotus.api` (values), `lotus.core` (flexbox layout with fixed sizes and grow, hit test, tree dump, headless host) and `lotus.render` (Skia paragraphs with wrapping, ellipsis, line height and letter spacing; rounded backgrounds, borders and soft shadows; bundled fonts; PNG snapshots) and `lotus.kit` (the Auvyx design system: tokens, type scale, fonts, components) are built and tested; `lotus.desktop` opens real windows with mouse, keyboard, focus, text input, IME, clipboard and scrolling; `lotus.examples` holds the sample apps. Rows shrink like CSS `flex-shrink`. `lotus.motion` (springs) drives hover, transitions, smooth scrolling and the caret. `ui.editor` is a multi-line editor, and [Lotuspad](#lotuspad) is a whole app built on it. Next: sessions that survive a restart, keyed diff, layout animation. The repository also holds design rules in [`.claude/skills/`](.claude/skills/), distilled from *Effective Java* (3rd ed.) and *Functional Programming in Scala*. Each skill has an English `SKILL.md` for agents and a Vietnamese `SKILL.vi.md` for readers.

| Skill | Covers |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.md) | When to use OOP, when to use FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.md) | Views, keys, effects, state machines, animation, frame, headless (from GPUI and Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.md) | Class and public API design |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.md) | Generics, enums, sealed hierarchies |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.md) | Errors, concurrency, persistence |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.md) | Pure functions, ADTs, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.md) | Combinators, laws, monoids, property tests |
