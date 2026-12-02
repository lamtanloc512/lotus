# lotus-ui

A declarative UI framework for Java 25: the UI is a pure function of state, drawn on the GPU, running on macOS, Windows and Linux.

## Mandatory rules

1. **Java 25**, no preview features.
2. **Use the skills before writing code.** Every new design starts with `paradigm-choice`, then load skills by task:

   | Task | Skill |
   |---|---|
   | New type, module or API | `paradigm-choice` (always, first) |
   | Views, handlers, keys, runtime, frame, animation, input, headless host | `ui-architecture` |
   | Class, record, factory, builder, public method | `java-api-design` |
   | Generics, enums, sealed hierarchies, switch over types | `java-types-generics` |
   | Exceptions, Result, concurrency, persistence | `java-errors-concurrency` |
   | ADTs, pure functions, Result, Cmd, Model-Update-View | `fp-in-java` |
   | Combinators, laws, monoids, property tests | `fp-algebraic-design` |

3. **Functional core, OOP shell.** `update`, `view`, `layout`, `diff` are pure functions. Native resources and the event loop are encapsulated objects.
4. **Every law has a property test** (jqwik). Core code does not merge without tests.
5. When reviewing, run the checklist at the end of each relevant skill.
6. **Bilingual docs.** `SKILL.md`, `CLAUDE.md`, `README.md` and `docs/**/*.md` are English (read by agents). Each has a Vietnamese reader copy beside it (`*.vi.md`). Change one, change the other in the same commit.

## Decisions (2026-12-02, see `docs/research/gpui-rune.md`)

- Both handler styles: `S -> S` functions (`Program.simple`) and `Msg` + `update` (`Program.of`).
- Layout: our own flexbox subset in pure Java, in `lotus.core`.
- Renderer: Skia through Skija first, behind the `lotus.render` interface.
- Animation: a separate pure module, `lotus.motion`.

## Modules

| Module | Role | Paradigm | Status |
|---|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result`: public types | FP | built |
| `lotus.motion` | Springs, tracks, `Live<T>` | FP | planned |
| `lotus.core` | Flexbox layout, hit test, tree dump, headless host (built); keyed diff, state machines, windowed runtime (planned) | FP core + OOP runtime | partly built |
| `lotus.render` | Drawing with Skia (Skija) | OOP, local mutation | planned |
| `lotus.platform` | Service interface: windows, input, IME, accessibility | OOP | planned |
| `lotus.platform.{macos,windows,linux}` | One provider per operating system | OOP | planned |

`lotus.api`, `lotus.motion` and `lotus.core` may only `requires java.base` (and each other).

## Build

Maven 3.9 with a JDK 25 on `JAVA_HOME`. The `lotus-ui` cloud environment's setup script installs Temurin 25 at `/opt/jdk-25`:

```bash
JAVA_HOME=/opt/jdk-25 mvn -q verify
```

Each Maven module is a JPMS module (`src/main/java/module-info.java`). Tests use JUnit 5, jqwik and AssertJ and run on the class path.

## Working with the repo

Before each task: `git fetch origin main` and work on the newest code. Before pushing, fetch again; if main moved, rebase.
