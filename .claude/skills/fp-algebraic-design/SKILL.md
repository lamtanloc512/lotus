---
name: fp-algebraic-design
description: Designing libraries by algebra, combinators and laws in lotus-ui, distilled from Functional Programming in Scala (the Red Book) parts 2 and 3. Use when designing composable APIs (layout, style, animation, CSS parser), defining the laws of a type, using monoids, collecting many errors, or writing property-based tests with jqwik. Keywords - combinator, algebra, laws, monoid, applicative, traverse, property-based testing, jqwik, parser combinator.
---

# Algebraic design (Red Book parts 2 and 3)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

## 1. Design order (ch.7)

1. **Data type**: `Layout`, `Style`, `Animation`, `Parser<T>`.
2. **A few primitives**: usually 3–5.
3. **Laws** the primitives must satisfy.
4. Derived **combinators**, written in terms of the primitives.
5. Only then the **implementation**.

Write the laws into the type's Javadoc, then turn each law into a property test.

## 2. Combinators (ch.9)

A good API = few primitives + many ways to combine them. Layout example:
```java
column(a, b, c).gap(8).padding(16)
row(icon, text).align(CENTER)
stack(background, content)
```
Each combinator takes values and returns a new value of the same type, so they compose without limit.

## 3. Monoids (ch.10)

Monoid = `empty()` + `combine(a, b)` satisfying:
- **Associativity**: `combine(combine(a, b), c) == combine(a, combine(b, c))`
- **Identity**: `combine(empty(), a) == a == combine(a, empty())`

Where they appear in lotus-ui:
| Type | `empty()` | `combine` |
|---|---|---|
| `Style` | no properties | right-hand properties override left-hand ones |
| `Rect` dirty region | empty | union of both regions |
| `Insets` | 0 | per-edge sum |
| `Cmd` | do nothing | `batch(a, b)` |

Associativity means combining works as a tree, in parallel, or incrementally, which is why `Stream.reduce(empty, combine)` is correct under `parallel()`.

## 4. Monad, Applicative, Traverse (ch.11–12)

| Need | Shape | Example |
|---|---|---|
| A step **depends** on the previous result | `flatMap` | Parse a number, then range-check it |
| Steps are **independent**, collect **all** errors | `map2` / applicative | Form validation reporting all three bad fields at once |
| Turn `List<Result<T>>` into `Result<List<T>>` | `traverse` / `sequence` | Parse a list of CSS values |

Java has no higher-kinded types: write `map2` and `traverse` concretely for each type that needs them (`Result`, `Validation`); do not abstract over them.

## 5. Property-based testing with jqwik (ch.8)

Test **properties** that hold for every input; the library generates data and shrinks counter-examples.
```java
@Property
void styleCombineIsAssociative(@ForAll("styles") Style a, @ForAll("styles") Style b, @ForAll("styles") Style c) {
    assertThat(a.combine(b).combine(c)).isEqualTo(a.combine(b.combine(c)));
}

@Property
void diffThenPatchRebuildsTree(@ForAll("trees") Node before, @ForAll("trees") Node after) {
    assertThat(Patch.apply(before, Diff.of(before, after))).isEqualTo(after);
}
```
Properties that must have tests:
- Monoid laws for every monoid.
- `diff` then `patch` rebuilds the target tree; `diff(x, x)` is empty.
- Layout: children never exceed the parent's bounds under constraints; measuring twice gives the same result.
- Parsers: `parse(print(x)) == x` (round-trip).

Write generators (`@Provide Arbitrary<Node>`) with a depth limit so trees do not explode.

## Review checklist

- [ ] Every new type documents its laws in Javadoc.
- [ ] Every law has an `@Property` test.
- [ ] Combinators return new values of the same type and never mutate.
- [ ] Any combine used in parallel has proven associativity.
