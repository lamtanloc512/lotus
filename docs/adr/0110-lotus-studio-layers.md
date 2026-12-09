# 110. Lotus Studio: Lotuspad again, in clean-architecture layers

> Vietnamese reader copy: [0110-lotus-studio-layers.vi.md](0110-lotus-studio-layers.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-09
- **Status:** Proposed
- **Context:** Lotuspad's core (`lotus-pad`, ADR 0089) is one package of 112 files and about 73,000 lines. Its owner
  cannot find their way in it. A study on the branch of ADR 0109 measured why splitting it in place is costly:
  - `Pad.Msg` is sealed and has 803 types under it; on the class path a sealed type's subtypes must share its package;
  - 107 of the 112 files depend on each other in one cycle, because features call `Pad.update` and each other's
    helpers directly, and about 40 files hold state, update and view together;
  - 106 update functions still reach ports through `Pad.Env`;
  - splitting into layers would make about 1,700 declarations public.

  The rule itself already holds function by function: no view calls an update, no update calls a view. What is
  missing is a structure that shows it and a build that keeps it.

## Decision

**A new module, `lotus-studio`, rebuilds Lotuspad in layers, and features are copied into it one at a time.**
`lotus-pad` stays as it is and keeps shipping until Lotus Studio does what it does; then it is retired by a later ADR.

**Five layers, one package each, inner layers never naming outer ones:**

| Layer | Package | Holds | May use |
|---|---|---|---|
| Domain | `lotus.studio.domain` | the state (`Studio`) and each feature's state, its messages and its pure rules | `lotus.api`, `lotus.kit` values; nothing that does I/O |
| Application | `lotus.studio.application` | the framework (`Handler`, `Reaction`, `Request`, `Performer`, `Dispatcher`) and each feature's handler: a message in, the next state and the requests out | domain |
| Infrastructure | `lotus.studio.infrastructure` | the `Performer`s: what reads and writes files, runs git, talks to language servers | application, domain, any library |
| UI | `lotus.studio.ui` | the views: state in, a `Node` tree out | domain, `lotus.kit` |
| Boot | `lotus.studio.boot` | `main` and the container's producers: the folder from the configuration, the dispatcher of every bean found, the window | everything |

Each layer has a subpackage per feature (`domain.theme`, `application.theme`, `ui.theme`, …), so one feature reads
top to bottom: its state and messages, its handler, its performers, its view.

**The framework**, in `lotus.studio.application`:

- `Message` (in the domain) is a plain interface. Each feature's messages are a sealed interface of their own, in
  their own package, so the compiler still checks each feature's `switch` and no package holds every message.
- `Handler<M>` answers one family of messages: `(Studio, M) -> Next<Studio, Message>`. It holds nothing and does no I/O.
- `Request<T>` is a record that asks for I/O and says what it answers (`ReadTheme(Path) implements Request<Look>`).
  A handler asks with `Requests.ask(request, onResult)`, a `Cmd` whose work fails if run unbound.
- `Performer<R>` performs one kind of request: the only place I/O happens. Infrastructure implements it.
- `Reaction` runs after every message, in the order of its `priority()`.
- `Dispatcher` holds them: it gives a message to its one handler, runs the reactions in order, and binds each request
  to its performer before `Loop` runs the command. It refuses two handlers for one message, two reactions with one
  priority, and a request with no performer, when it is made.
- A feature never calls another feature's handler. It sends a message (`Requests.send(message)`), which the
  dispatcher answers next.
- Messages from outside come in as CDI events. A bean that learns something nobody asked for (a change on disk, a
  server's report) fires a `Message` with `Event<Message>`; `application.Inbox` observes every `Message`, queues it,
  and the window's program reads the queue from its start (`Inbox.attach`), so the message reaches the dispatcher as
  if the user had sent it. Events carry only these: an observer returns nothing, so requests that answer stay with
  the dispatcher and its performers. A bean that holds a resource starts and stops on the container's `Startup` and
  `Shutdown` events (`jakarta.enterprise.event`).

**The container joins the parts.** Quarkus's CDI container, ArC (`quarkus-arc`, built by `quarkus-maven-plugin`;
no platform BOM, which would re-pin the other modules' libraries), finds every `Handler`, `Reaction` and `Performer`:
each is a `@Singleton` bean, and a performer gets what it needs by `@Inject` (`StudioHome`, the folder named by
`lotus.studio.home`, `~/.lotus-studio` by default). Launch options are configuration, not arguments:
`boot.StudioConfig` is a `@ConfigMapping` of the `lotus.studio.*` keys (`home`, `dark`, `window.title`, `window.width`,
`window.height`), read from `application.properties`, system properties (`-Dlotus.studio.dark=true`) or the
environment. `boot.StudioBeans` makes from it the `Dispatcher` (from `@All` of each part), the `Program` and its
`WindowOptions`; `boot.StudioApp` is the `@QuarkusMain` that gets those two and opens the window on the thread that
called `main`, and nothing else. A new feature adds
beans and changes nothing in `boot`. The layers name only `jakarta.inject`'s annotations; `io.quarkus` and the
configuration API are named in `boot` alone. A request with no performer bean stops the container at start, since
`Dispatcher.of` refuses it.

**Kept by tests:** `ArchitectureTest` holds the layers as ArchUnit rules over the compiled classes: each layer is
used only by the layers outside it; domain, application and UI use no file, network or process API; every
`Performer` lives in infrastructure; handlers and reactions have no instance fields; domain and UI use nothing of
CDI and only boot names the container; every handler, reaction and performer is a `@Singleton`, so none is missed.
`StudioAppTest` is a `@QuarkusTest`: it gets the dispatcher from the container, as the app does. The dispatcher's laws (one owner
per message, reactions by priority, the empty dispatcher changes nothing, every request bound to one performer) are
jqwik properties in `DispatcherLawsTest`.

**Copying a feature** means: its state and messages to `domain.<feature>`, its update to a handler in
`application.<feature>` (each `Cmd.perform` becomes a request), its I/O to performers in
`infrastructure.<feature>`, its view to `ui.<feature>`, its tests beside them. Its code is copied from `lotus-pad`
and changed only where the layers need it.

**First milestone:** the framework, `ArchitectureTest`, `DispatcherLawsTest`, and Select Color Theme (bundled looks,
Follow system, and VS Code theme files in `~/.lotus-studio/themes`), running in a window.

**Second feature:** the folder panel. ⌘O opens a folder through the system's dialog; the panel lists it, folders
first, and a folder's row unfolds it; the folder open last is opened again at launch (`folder=` in the settings).
`infrastructure.files.FolderWatcher` follows the root and the unfolded folders and fires `FilesMessage.Changed`,
which reaches the panel through the `Inbox`; it is the first use of events and of `Startup` and `Shutdown`.

**The order of the rest** is kept in [`docs/studio/roadmap.md`](../studio/roadmap.md): what each step copies from
`lotus-pad`, and which messages come from outside.

## Consequences

- A reader starts from a layer and a feature name, and the build keeps the layers apart.
- Two apps live side by side until Studio catches up; a fix to a copied feature is made in both or only in Studio.
- Copying is slower than moving: features that call each other's update directly (the editor, panes, the agent)
  need their calls turned into messages.
- Each feature's sealed message family lives in that feature's package, so the rule that a sealed type's subtypes
  share its package holds without a module descriptor. `lotus-studio` is a named module all the same; it will need
  care when it first requires `lotus-agent`, an automatic module.
