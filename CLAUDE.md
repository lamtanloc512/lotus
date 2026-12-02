# lotus-ui

A declarative UI framework for Java 25: the UI is a pure function of state, drawn on the GPU, running on macOS, Windows and Linux.

## Mandatory rules

1. **Java 25**, no preview features.
2. **Use the skills before writing code.** Every new design starts with `paradigm-choice`, then load skills by task:

   | Task | Skill |
   |---|---|
   | New type, module or API | `paradigm-choice` (always, first) |
   | Class, record, factory, builder, public method | `java-api-design` |
   | Generics, enums, sealed hierarchies, switch over types | `java-types-generics` |
   | Exceptions, Result, concurrency, persistence | `java-errors-concurrency` |
   | ADTs, pure functions, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinators, laws, monoids, property tests | `fp-algebraic-design` |

3. **Functional core, OOP shell.** `update`, `view`, `layout`, `diff` are pure functions. Native resources and the event loop are encapsulated objects.
4. **Every law has a property test** (jqwik). Core code does not merge without tests.
5. When reviewing, run the checklist at the end of each relevant skill.
6. **Bilingual docs.** `SKILL.md`, `CLAUDE.md` and `README.md` are English (read by agents). Each has a Vietnamese reader copy beside it (`SKILL.vi.md`, `CLAUDE.vi.md`, `README.vi.md`). Change one, change the other in the same commit.

## Planned modules

| Module | Role | Paradigm |
|---|---|---|
| `lotus.api` | `Node`, `Msg`, `Cmd`, styles: public types | FP |
| `lotus.core` | Model-Update-View loop, layout, diff | FP core + OOP runtime |
| `lotus.render` | Drawing with Skia | OOP, local mutation |
| `lotus.platform` | Service interface: windows, input, IME, accessibility | OOP |
| `lotus.platform.{macos,windows,linux}` | One provider per operating system | OOP |

`lotus.api` and `lotus.core` may only `requires java.base`.

## Working with the repo

Before each task: `git fetch origin main` and work on the newest code. Before pushing, fetch again; if main moved, rebase.
