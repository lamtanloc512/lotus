---
name: java-api-design
description: Rules for designing classes and public APIs in lotus-ui, distilled from Effective Java (3rd ed.) chapters 2, 4 and 8. Use when writing or reviewing a class, record, interface, constructor, factory, builder or public method, or when deciding whether to export a package. Keywords - public API, static factory, builder, immutability, composition, encapsulation, defensive copy, Optional.
---

# API design (Effective Java ch.2, 4, 8)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

A public API is a promise forever: adding is easy, taking back is impossible. Default to **small, immutable, closed**.

## Creating objects

| Rule | Item | In lotus-ui |
|---|---|---|
| Static factories instead of public constructors | 1 | `Color.rgb(1, 2, 3)`, `Insets.of(8)`, `Node.text("Hi")` |
| Builder at ≥ 4 parameters or many optional ones | 2 | `TextStyle.builder().size(14).weight(BOLD).build()` |
| Utility classes get a `private` constructor | 4 | `final class Layouts { private Layouts() {} }` |
| Inject dependencies through the constructor, no global `static` | 5 | `Runtime(Platform platform, Clock clock)` |
| No needless objects in hot loops; avoid boxing | 6 | Cache `Pattern`s; use `int`/`float`, not `Integer`/`Float` |
| Close resources with try-with-resources; never rely on finalizers/cleaners | 8–9 | `Surface`, `Font`, `Window` are `AutoCloseable` |

## Classes and interfaces

| Rule | Item | How |
|---|---|---|
| Minimise accessibility | 15 | Default to `private` or package-private; `exports` only API packages in `module-info` |
| Never `public` fields (except immutable `static final` constants) | 16 | Accessors or record components |
| Immutable by default | 17 | `record`, or `final class` + `private final` fields + no setters |
| Composition over inheritance | 18 | Wrap and forward; never extend a concrete class |
| Prohibit inheritance unless designed for it | 19 | Classes `final` by default; constructors never call overridable methods |
| Interfaces over abstract classes | 20 | Interface + `default` methods; skeletal class when needed |
| Interfaces only define types | 22 | No "constant interfaces" |
| Nested classes are `static` | 24 | Non-static inner classes hold a hidden reference and leak memory |

## Methods

| Rule | Item | How |
|---|---|---|
| Check parameters first | 49 | `Objects.requireNonNull(x, "x")`; records validate in the compact constructor |
| Defensive copies: copy first, then validate | 50 | `List.copyOf(children)` in the record constructor |
| Clear names, few parameters (≤ 4), interfaces as parameter types | 51 | Group related parameters into a record |
| Overload judiciously | 52 | No two overloads with the same arity whose types can be confused |
| Never return `null` for a collection | 54 | Return `List.of()` |
| `Optional` only as a return type | 55 | Never as a field, parameter or collection element |
| Javadoc on every public element | 56 | State preconditions, postconditions, allowed thread, immutability |

## Java 25 defaults

- `record` for every value type (replaces hand-written Items 10–12).
- Compact constructors for validation and defensive copies:
  ```java
  public record Box(List<Node> children, Insets padding) implements Node {
      public Box {
          children = List.copyOf(children);   // Item 50
          Objects.requireNonNull(padding, "padding");
      }
  }
  ```
- `var` for locals when the right-hand side makes the type obvious.

## Review checklist

- [ ] No public constructor that a static factory would serve better.
- [ ] No mutable `public` field, no setters on value types.
- [ ] Any non-`final` class states why in its Javadoc.
- [ ] Incoming collections are copied; outgoing collections are unmodifiable.
- [ ] No `null` returns; `Optional` only as a return type.
- [ ] New packages are not exported by default.
