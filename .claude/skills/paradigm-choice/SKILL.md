---
name: paradigm-choice
description: Decide OOP vs FP for a new type, module or API in lotus-ui (Java 25). Use BEFORE creating any class, record, interface, sealed hierarchy or module, and when reviewing a design. Keywords - design, new type, OOP vs FP, record vs class, sealed vs interface, functional core imperative shell.
---

# Choosing OOP or FP

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

Root rule: **functional core, imperative shell**.
- **FP** for everything that is *data* or *computation*.
- **OOP** for everything that is a *resource with a lifecycle*, and for *extension points* third parties plug into.

## Decision table

| Situation | Choose | Code shape |
|---|---|---|
| Data: state, message, style, theme, size, colour | FP | immutable `record` |
| **Closed** set of types, new **operations** added often | FP | `sealed interface` + `record` + exhaustive `switch` |
| **Open** set of types, others add new **types** | OOP | `interface` + polymorphism, loaded via `ServiceLoader` |
| Transformations: layout, diff, validation, hit-testing | FP | pure `static` function, reads/writes nothing but its arguments |
| Combining: styles, constraints, dirty regions | FP | monoid: `empty()` + associative `combine(a, b)` |
| Effects: network, files, timers, clipboard | FP | effects as data (`Cmd`), executed only by the runtime |
| Native resources: window, surface, font, texture | OOP | encapsulating `final class implements AutoCloseable` |
| Stateful engine: event loop, scheduler | OOP | one object owns the mutable state behind a small public API |
| Modes and phases: hover delay, drag, IME, retries | FP | state machine: `sealed` state + pure `step(state, event)` returning effects (see `ui-architecture`) |
| Animated values | FP | analytic spring track in `lotus.motion`, sampled by the runtime; `view` sets targets only |
| Hot loops (per-frame rendering) | Local mutation | mutable inside, pure from the outside (Red Book ch.14) |
| Public API surface | OOP hygiene | static factories, builders, `final`, minimal exports (see `java-api-design`) |

## Two quick questions

1. **Does it have identity and a lifecycle?** Yes (window, connection, texture) → object. No (colour, size, state) → record.
2. **Expression problem:** if what gets added later is *new types* → OOP interface. If it is *new operations* over known types → FP sealed + switch.

## Boundaries

- FP code must **not** hold references to lifecycle-bearing OOP objects. The pure core takes and returns values; the OOP shell calls the core.
- Mutation is allowed only inside an OOP object or inside a single function, and **never leaks**: never return mutable arrays or collections, never retain mutable arguments.
- Java has no higher-kinded types: do **not** build abstract `Monad<F>`. Each concrete type (`Result`, `Cmd`, `Parser`) gets its own `map` and `flatMap`.

## Checklist before writing

- [ ] The type's Javadoc states whether it is a value (FP) or a resource/engine (OOP).
- [ ] If a value: `record`, every field immutable, collections wrapped with `List.copyOf`.
- [ ] If a closed set: `sealed`, and no `switch` over it has a `default` branch.
- [ ] If a resource: `AutoCloseable`, safe to close more than once, documents which thread may call it.
- [ ] Effects live in the shell, never inside `update`, `view`, `layout` or `diff`.
