# lotus-ui

A declarative, GPU-rendered, cross-platform UI framework written in Java 25.

[Đọc bằng tiếng Việt](README.vi.md)

```java
record Model(int count) {}
sealed interface Msg permits Inc, Dec {}
record Inc() implements Msg {}
record Dec() implements Msg {}

static Model update(Model m, Msg msg) {
    return switch (msg) {
        case Inc _ -> new Model(m.count() + 1);
        case Dec _ -> new Model(m.count() - 1);
    };
}

static Node view(Model m) {
    return column(
        text("Count: " + m.count()).size(24),
        row(button("-", new Dec()), button("+", new Inc()))
    ).gap(8).padding(16);
}
```

## Status

Design phase. The repository holds design rules in [`.claude/skills/`](.claude/skills/), distilled from *Effective Java* (3rd ed.) and *Functional Programming in Scala*. Each skill has an English `SKILL.md` for agents and a Vietnamese `SKILL.vi.md` for readers.

| Skill | Covers |
|---|---|
| [`paradigm-choice`](.claude/skills/paradigm-choice/SKILL.md) | When to use OOP, when to use FP |
| [`java-api-design`](.claude/skills/java-api-design/SKILL.md) | Class and public API design |
| [`java-types-generics`](.claude/skills/java-types-generics/SKILL.md) | Generics, enums, sealed hierarchies |
| [`java-errors-concurrency`](.claude/skills/java-errors-concurrency/SKILL.md) | Errors, concurrency, persistence |
| [`fp-in-java`](.claude/skills/fp-in-java/SKILL.md) | Pure functions, ADTs, Result, Cmd |
| [`fp-algebraic-design`](.claude/skills/fp-algebraic-design/SKILL.md) | Combinators, laws, monoids, property tests |
