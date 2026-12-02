---
name: java-types-generics
description: Rules for generics, enums, sealed hierarchies and pattern matching in lotus-ui, distilled from Effective Java (3rd ed.) chapters 5 and 6 plus Java 25. Use when writing generic types, wildcards, enums, sealed type trees, switches over types, or annotations. Keywords - generics, PECS, wildcard, raw type, enum, EnumSet, EnumMap, sealed, record pattern, switch.
---

# Types, generics, enums (Effective Java ch.5, 6 + Java 25)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

## Generics

| Rule | Item | How |
|---|---|---|
| No raw types | 26 | `List<Node>`, never `List` |
| Never ignore unchecked warnings | 27 | Fix the cause; if provably safe, `@SuppressWarnings` on the narrowest scope with a comment why |
| Lists over arrays | 28 | Arrays are covariant and checked at run time; generics are checked at compile time |
| Prefer generic types and methods | 29–30 | `static <T> Result<T> ok(T value)` |
| **PECS**: Producer `extends`, Consumer `super` | 31 | See below |
| Combine generics and varargs carefully | 32 | `@SafeVarargs` only on `static`/`final`/`private` methods that never write to the array |

PECS in lotus-ui:
```java
// a handler CONSUMES events  → super
Node onClick(Consumer<? super ClickEvent> handler);
// a list PRODUCES nodes      → extends
static Node column(List<? extends Node> children);
// comparison
static <T extends Comparable<? super T>> T max(List<? extends T> xs);
```
Return types **never** use wildcards.

## Enums

| Rule | Item | How |
|---|---|---|
| Enums instead of `int` constants | 34 | `enum Align { START, CENTER, END, STRETCH }` |
| Never use `ordinal()` | 35 | Add a dedicated field if a number is needed |
| `EnumSet` instead of bit fields | 36 | `EnumSet<Modifier> mods` for Shift, Ctrl, Alt, Meta |
| `EnumMap` instead of ordinal-indexed arrays | 37 | `EnumMap<Edge, Float>` |
| Extensible enums → interface | 38 | Only when third parties truly need it |
| Annotations over naming patterns | 39 | |
| Always `@Override` | 40 | |

## Sealed hierarchies (Item 23, Java 25 edition)

A closed set of types = `sealed interface` + `record` + exhaustive `switch`. This is the FP algebraic data type (see `fp-in-java`).

```java
public sealed interface Node permits Box, Text, Image, Spacer {}

static Size measure(Node node, Constraints c) {
    return switch (node) {
        case Box(var children, var padding) -> measureBox(children, padding, c);
        case Text t                         -> measureText(t, c);
        case Image(var src, var fit)        -> measureImage(src, fit, c);
        case Spacer _                       -> Size.ZERO;
    };
}
```

- **No `default` branch** when switching over a sealed type: adding a type makes the compiler flag every place to update.
- Use record patterns to destructure; `_` for unused parts.
- Guard with `when`: `case Text t when t.content().isEmpty() -> Size.ZERO;`

## Review checklist

- [ ] No raw types; no unchecked warning silently swallowed.
- [ ] Generic parameters follow PECS; return types have no wildcards.
- [ ] No `ordinal()`, no `int` bit fields.
- [ ] Switches over sealed types have no `default`.
