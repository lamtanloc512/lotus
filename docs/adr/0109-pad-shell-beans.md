# 109. Lotuspad's shell is beans that talk through events

> Vietnamese reader copy: [0109-pad-shell-beans.vi.md](0109-pad-shell-beans.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-09
- **Status:** Proposed
- **Context:** Lotuspad's core is pure (each feature's `update` and `view`), but the shell that joins the features follows no convention, so a reader cannot tell where to start:
  - `Pad.Env`, a record of 17 ports built by hand in `Lotuspad.main`, is passed to every `update`, so every function can reach every port;
  - `Pad.step` routes each feature's messages with a hand-written `switch`;
  - `Pad.update` runs the features that watch every message as eight nested calls (`Harness.checked(Terminals.follow(Workbench.reveal(Decor.follow(Outline.follow(Blame.follow(Changes.follow(Code.follow(…))))))))`), so their order lives in the nesting;
  - I/O is written as `Cmd.perform(() -> port.call())` lambdas inside `update`, so a test can only run them, not read what was asked.

  The next phase lets plugins join Lotuspad and talk to it over HTTP and sockets. A plugin needs a stable set of events to listen to and send, and a place to plug in; today there is neither. A spike (branch `spike/quarkus-arc`, `docs/research/quarkus-arc-spike.md` there) showed Quarkus 4.0.1's CDI container, ArC, runs Lotuspad: it builds, opens the JWM window on the first thread, packages `Lotuspad.app` with the JDK's AOT cache (`quarkus.package.jar.type=aot-jar`, 5,332 of 6,949 classes from the cache), and the tests stay plain unit tests. It costs about 55 ms at launch (714 → 769 ms to the first frame, packaged) and about 30 jars (11 MB).

## Decision

**The container.** Lotuspad's shell is built by Quarkus ArC (Quarkus 4). The beans and the order they run in are found at build time; a missing or ambiguous port fails the build. ArC builds only the shell. The pure functions keep their signatures and are called from beans. No `@QuarkusTest`: the tests build the same beans by hand (`Shell.of(...)`), as the 2.3k tests build `Env` today.

**Five roles.** Every class of the shell is one of them, said by its interface and its CDI annotations:

| Role | Interface | Scope | Holds ports | Does |
|---|---|---|---|---|
| Handler | `Handler<M extends Pad.Msg>` | `@Singleton` | no | answers the messages it owns with the feature's pure `update`: a new `Model` and the effects it asks for |
| Reaction | `Reaction` | `@Singleton`, `@Priority(n)` | no | runs after every message, in priority order; replaces one `follow` |
| Effect | `Effect<E extends Pad.Effect>` | `@ApplicationScoped` | yes, by `@Inject` constructor | performs one kind of effect off the UI thread and answers with a message |
| Source | `Source` | `@ApplicationScoped` | yes | sends messages that start outside: the file watcher, process output, the agent's events, language servers' notifications; later, plugins |
| Store | `Store` (one) | `@ApplicationScoped` | no | holds the `Model`, runs one message at a time on the UI thread, then hands the asked effects to `Loop` |

**One way a message goes.** `Msg → Handler (pure) → Reactions (pure, by @Priority) → new Model + effects asked → Effect beans (I/O, off the UI thread) → Msg`. The state changes only in the Store, on the UI thread, in the order messages come, as `Loop` does today; nothing changes state from an `@ObservesAsync` observer.

**Effects are values.** An effect is a record under `sealed interface Pad.Effect` (`ReadBlame(Path file)`, `SavePrefs(Prefs prefs)`, …). A handler asks for one with `Effects.ask(effect, onResult)`, which gives a `Cmd.Perform` whose work is the record (`Effects.Ask`); calling it unbound fails. Before `Loop` runs a command, the Store binds each `Ask` to the `Effect` bean of its type. So a handler's test reads which effects were asked and with what, without running them; the shell's test binds fake effect beans. `Cmd`, `Loop` and `lotus.api` do not change.

**Events are the plugin surface, later.** Plugins will be written in any language and compiled to WebAssembly, loaded and unloaded while Lotuspad runs, and sandboxed: a plugin reaches nothing but the functions the host gives it. The model is Flexy's (`wit/flexy.wit` and `docs/PLUGINS.md` in `lamtanloc512/Agent-Harness`): an interface in WIT, values crossing as JSON text, registrations only during the plugin's `init` and undone at unload, events by name that a plugin subscribes to or handles at a priority (`emit`, `call`, `collect`, `reply`), a time and memory budget on every call, and capabilities the user grants. HTTP routes, WebSockets and outbound requests belong to the host; a plugin registers them and the host serves them. The next ADR picks the WebAssembly runtime on the JVM, the WIT package and the events to publish. This ADR leaves the seam for it:

- Messages and effects stay internal and free to change. What a plugin sees is a named event with a JSON payload, made from a message by a mapping the host owns, so renaming a record never breaks a plugin.
- A plugin never runs on the UI thread: delivering an event to plugins is an `Effect`, and what a plugin sends back, or starts from a route, a socket or a schedule, enters as a `Source` sending messages. A slow or failing plugin costs no frame and cannot change the `Model` except through a message.
- Reactions are ordered by `@Priority` as plugin handlers are ordered by theirs, lowest first, so a plugin's handler can be placed among Lotuspad's own.

**Moving to it, feature by feature.**

1. The Store, the five interfaces, `Effects`, the producers of today's ports (`PadBeans`) and the Quarkus build and packaging (`build-app.sh`, `train-app.sh`, `app-image.sh`) land first. `Pad.update` is the one handler for every message not yet moved, and the eight `follow` calls are one reaction, so Lotuspad behaves as before.
2. Each feature then moves on its own commit: its messages to a `Handler`, its `follow` to a `Reaction` with a priority that keeps today's order, its `Cmd.perform` lambdas to effect records and `Effect` beans, and its case leaves `Pad.step`. The first two are `ThemePicker` (a handler, two ports) and `Blame` (a reaction and an effect on `GitPort`).
3. When no code reads `Pad.Env`, `Pad.step` or the nested `follow` calls, they are deleted.

Laws (jqwik, `ShellLawsTest`):

- a message is owned by at most one handler; the registry refuses two owners;
- reactions run in `@Priority` order, whatever order the container lists them in;
- with no handlers and no reactions, a message leaves the `Model` as it was and asks for nothing;
- binding effects does not change the `Model`, and every asked effect is bound to exactly one `Effect` bean, or the shell fails at start, not when the effect is asked;
- moving a feature changes no answer: for generated messages, the moved handler and the old `Pad.update` give equal `Model`s and ask for the same effects.

## Consequences

- A reader starts from the role: what a feature does is its `Handler`, what it watches is its `Reaction`, what it touches outside is its `Effect` beans and their `@Inject` constructors.
- Handlers and reactions hold no ports, so they cannot do I/O by accident.
- Launch is about 55 ms slower and the package about 11 MB larger; `LongBench` and the time to first frame are measured before and after the first step.
- AgentScope's logging goes through Quarkus's log manager; `LogFile` is checked to still catch it.
- The packaging scripts start Quarkus's `aot-jar` layout on every platform.
