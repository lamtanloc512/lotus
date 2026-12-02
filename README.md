# lotus-ui

A declarative, GPU-rendered, cross-platform UI framework written in Java 25.

[Đọc bằng tiếng Việt](README.vi.md)

![Agent panel in the Auvyx light theme, rendered headlessly](docs/images/agent-panel.png)

<p align="center"><img src="docs/images/agent-panel-dark.png" alt="The same panel in the Auvyx dark theme" width="49%"> <img src="docs/images/counter.png" alt="Counter card" width="49%"></p>

Rendered without a window by [`Gallery`](lotus-examples/src/main/java/lotus/examples/Gallery.java) (Skia on the CPU, 2x) in the **Auvyx design system** (`lotus.kit`): the Auvyx components' default tokens, light and dark, and their fonts Recursive, Cascadia Code and Bricolage Grotesque. The views hold no colour or size of their own; the dark panel is the same code with `Theme.dark()`. Fonts are part of the theme: `Theme.light().withFonts(Fonts.platform())` uses the operating system's UI fonts instead ([example](docs/images/agent-panel-platform-fonts.png)).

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

## Status

`lotus.api` (values), `lotus.core` (flexbox layout with fixed sizes and grow, hit test, tree dump, headless host) and `lotus.render` (Skia paragraphs with wrapping, ellipsis, line height and letter spacing; rounded backgrounds, borders and soft shadows; bundled fonts; PNG snapshots) and `lotus.kit` (the Auvyx design system: tokens, type scale, fonts, components) are built and tested; `lotus.desktop` opens real windows (mouse input so far); `lotus.examples` holds the sample apps. Rows shrink like CSS `flex-shrink`. Next: keyboard and focus, then animation. The repository also holds design rules in [`.claude/skills/`](.claude/skills/), distilled from *Effective Java* (3rd ed.) and *Functional Programming in Scala*. Each skill has an English `SKILL.md` for agents and a Vietnamese `SKILL.vi.md` for readers.

| Skill | Covers |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.md) | When to use OOP, when to use FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.md) | Views, keys, effects, state machines, animation, frame, headless (from GPUI and Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.md) | Class and public API design |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.md) | Generics, enums, sealed hierarchies |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.md) | Errors, concurrency, persistence |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.md) | Pure functions, ADTs, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.md) | Combinators, laws, monoids, property tests |
