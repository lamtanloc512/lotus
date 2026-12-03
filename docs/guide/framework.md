# The Lotus framework: a tour

> Vietnamese reader copy: [framework.vi.md](framework.vi.md). Back to the [README](../../README.md).

![Agent panel in the Auvyx light theme, rendered headlessly](../images/agent-panel.png)

<p align="center"><img src="../images/agent-panel-dark.png" alt="The same panel in the Auvyx dark theme" width="49%"> <img src="../images/counter.png" alt="Counter card" width="49%"></p>

Rendered without a window by [`Gallery`](../../lotus-examples/src/main/java/lotus/examples/Gallery.java) (Skia on the CPU, 2x) in the **Auvyx design system** (`lotus.kit`): the Auvyx components' default tokens, light and dark, set in the operating system's own fonts: San Francisco on macOS, Segoe UI on Windows, the desktop's font on Linux (these images come from a Linux container, so Inter), and for code each platform's monospaced font (SF Mono, Cascadia Mono or Consolas, the desktop's `monospace`; DejaVu Sans Mono here). Families are stacks like CSS `font-family`, so code falls back only to other monospaced fonts. The views hold no colour or size of their own; the dark panel is the same code with `Theme.dark()`. Fonts are part of the theme: `Theme.light().withFonts(Fonts.auvyx())` uses the bundled Auvyx faces Recursive, Cascadia Code and Bricolage Grotesque instead ([example](../images/agent-panel-auvyx-fonts.png)). Text sits on CSS baselines (half-leading), so labels are centred in their buttons as in a browser.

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

<p align="center"><img src="../images/desktop-agents-dark.png" alt="The agent panel in a real window after clicking search-latency and Stop" width="70%"> <img src="../images/desktop-counter.png" alt="The counter in a real window after four clicks" width="28%"></p>

Screenshots of real windows (JWM, Skia on OpenGL, under Xvfb), taken after real clicks: the worktree selected and stopped, the counter at 2 after three "More" and one "Less". A press dragged from one button and released on another does nothing, as on every desktop. The window host runs the same loop and pointer machine as the headless one, and draws only when something changed.

## Keyboard and focus

```java
ui.column(
    ui.input(model.draft(), "Ask something…", Draft::new).autofocus(true),
    ui.button("Send", new Send())
).onKey("enter", new Send()).onKey("mod-k", new OpenSearch());   // mod: ⌘ on macOS, Ctrl elsewhere
```

<p align="center"><img src="../images/agent-panel-typing.png" alt="The composer focused, with a word selected" width="49%"> <img src="../images/desktop-typing.png" alt="A real window after typing a message and pressing Enter; the agent answered" width="49%"></p>

The composer has focus when the window opens; Enter sends, and the agent's answer arrives a moment later from a background command. Text fields are controlled (the value lives in the model) while the runtime owns the caret, the selection and input-method composition, so Vietnamese Telex and other IMEs work. Editing keys follow the platform: ⌥← and ⌥⌫ by word, ⌘← and ⌘⌫ to the line's edge, ⌘A ⌘C ⌘X ⌘V on macOS, the Ctrl equivalents elsewhere. Tab and Shift+Tab walk every field and button, with the Auvyx focus ring. Bindings bubble from the focused node to the root, and the deepest one wins. A binding may be a sequence of strokes (`.onKey("mod-k mod-s", msg)`): the runtime waits for the rest (Escape cancels, a second of silence fires a binding that is just the first stroke), and `.onChord(strokes -> msg)` tells the program what waits. The same script runs headless:

```java
var app = Headless.start(program, Size.of(1200, 780), text, Platform.MAC);
app.type("Run the auth suite").key("alt-shift-left").key("mod-x").key("enter").settle();
```

The left image is from `Gallery`. The right one is a real window under Xvfb after `xdotool type` and Return.

## Scrolling

```java
ui.column(ui.each(lines, Line::id, this::line)).grow(1).scrollY(ScrollAnchor.END)   // a chat
```

<p align="center"><img src="../images/agent-panel-sent.png" alt="A chat that overflowed, scrolled to its newest line, with a thin scrollbar" width="70%"></p>

A column with `scrollY` scrolls when its content is taller than it (give it `grow` or a height). The offset belongs to the runtime, so scrolling never re-runs `view`. The wheel or trackpad scrolls the innermost box under the pointer; ↑ ↓ Page Up, Page Down, Home and End scroll too when no field or binding takes them; Tab scrolls whatever it focuses into view. `ScrollAnchor.END` makes a chat open at its newest line and follow new ones while you are at the bottom; once you scroll up to read, new lines leave the view alone. Headless: `app.scroll(x, y, dy)`, and the dump shows `scroll /2/2 118.89/118.89`.

## Motion

```java
k.button("Send", new Send())                      // the kit's buttons fade on hover:
// .hover(Style.empty().background(primary.withAlpha(0.9))).transition(Kit.COLORS)
new Track(0, 100, 0, now, Spring.smooth()).value(now + 0.1)   // lotus.motion: exact at any moment
```

`lotus.motion` holds analytic springs: `Spring(duration, bounce)` (SwiftUI's terms) and `Track`, which gives the exact position and velocity at any moment and keeps both when retargeted, so a change of mind mid-animation never jumps. Views only state targets. The runtime animates hover styles and colour changes on boxes with `transition(spring)` (in OKLab, so fades look even), scrolls smoothly for keys, Tab and chats following new lines (the wheel and trackpad stay direct), blinks the caret, and on macOS fades scrollbars out after scrolling. Nothing animates when it first appears; `-Dlotus.reduceMotion=true` turns motion off. The window draws only while something moves, then sleeps until the next blink. Headless time is virtual: `app.hover(x, y).advance(Duration.ofMillis(100))`, `app.idle()`.

## Text, highlighting and icons

Highlighting is `editor.highlight(highlighter)`: a `Highlighter` colours one line at a time from the state the line starts in (inside a block comment, a text block...). The runtime remembers each line's start state and, after an edit, highlights again only from the changed line to the bottom of the screen; a property test checks this always equals highlighting the whole file. Colours come from `SyntaxTheme` in `lotus.kit`: `SyntaxTheme.parse(file)` reads `.tmTheme` property lists and VS Code JSON (comments and trailing commas allowed), and `style(root, scope)` matches selectors as TextMate does (dotted prefixes, `source.python string` context, `a - b` exclusion, the most specific rule per property, the later rule on a tie). Property tests write random themes in both formats and read them back unchanged.

Icons are `ui.icon(Icons.FOLDER)`: a `Node.Graphic` holding vector line icons (`lotus.api.Icon`, SVG paths stroked with round ends), sized and coloured by style; `lotus.kit.Icons` holds a set from Lucide, the icons the Auvyx and shadcn/ui components use (ISC, see `lotus-kit/NOTICE`). Pictures are `ui.picture(image)`: a `Node.Picture` showing a `lotus.api.Image` (a PNG, JPEG, GIF, WebP or BMP file's bytes, whose format and size `Image.of` reads from the header without decoding), sized like CSS `<img>` (its pixel size, scaled down to the width it gets; one side set, the other keeps the proportions) and drawn inside its box, centred, as large as fits or (`fit(SCALE_DOWN)`) no larger than it is; the renderer decodes it once and frees it when the program drops it (see `../research/pictures.md`). Boxes take double clicks (`onDoublePress`), menus on a right click or a Control-click (`onContextMenu`, given an `Anchor`: the point and the window's size) and presses that type a keystroke for the focused field (`pressKeys("mod-c")`, for a menu's Cut, Copy and Paste); `Kit.contextMenu(anchor, close, entries)` draws a menu from `MenuEntry` data, opening the other way near the window's edges. A rounded box can clip its children (`clip()`), and borders draw over children, so a dialog keeps its corners. An editor can be a chat box: `onSubmit(msg)` sends on Enter (Shift+Enter breaks the line) and `lists(true)` continues `- ` and `1. ` items. A window can leave its title bar to the program (`WindowOptions.titlebar(DRAWN)`): on macOS the content reaches the top edge under the window buttons, and a box marked `dragWindow()` moves the window from its empty parts and zooms it on a double click. `WindowOptions.menus(...)` fills the macOS menu bar; each `Menu.item(label, keystroke)` presses its keystroke, so it does what the shortcut does and shows it. Both talk to AppKit through Java's Foreign Function API.

Text is drawn without hinting, at sub-pixel positions, as macOS draws it: glyphs keep their designed shapes instead of being snapped to the pixel grid. Skia's paragraph engine always hints, so `SkiaText` keeps it for line breaking and measuring, then shapes each line again with an unhinted font and draws the glyph runs; a test checks that with the paragraph's own hinting this path draws exactly the paragraph's pixels (fallback fonts, letter spacing, bold and italic runs, wrapped lines, ellipsis).
