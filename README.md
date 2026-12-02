# lotus-ui

A declarative, GPU-rendered, cross-platform UI framework written in Java 25.

[Đọc bằng tiếng Việt](README.vi.md)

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

## Status

`lotus.api` (values) and `lotus.core` (flexbox layout, hit test, tree dump, headless host) are built and property-tested. Rendering, animation and windows come next. The repository also holds design rules in [`.claude/skills/`](.claude/skills/), distilled from *Effective Java* (3rd ed.) and *Functional Programming in Scala*. Each skill has an English `SKILL.md` for agents and a Vietnamese `SKILL.vi.md` for readers.

| Skill | Covers |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.md) | When to use OOP, when to use FP |
| [`ui-architecture`](.claude/skills/ui-architecture/SKILL.md) | Views, keys, effects, state machines, animation, frame, headless (from GPUI and Rune) |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.md) | Class and public API design |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.md) | Generics, enums, sealed hierarchies |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.md) | Errors, concurrency, persistence |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.md) | Pure functions, ADTs, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.md) | Combinators, laws, monoids, property tests |
