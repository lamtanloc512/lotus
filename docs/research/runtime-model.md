# The runtime model

> Vietnamese reader copy: [runtime-model.vi.md](runtime-model.vi.md). Keep both in sync in the same commit.

**Status:** accepted on 2026-12-02. Reflected in the `ui-architecture` skill, `fp-in-java`, `paradigm-choice` and
`CLAUDE.md`. These are the rules the runtime follows; the modules table in `CLAUDE.md` says which parts are built.

## Decisions

1. **Handlers:** both styles. Small apps use inline `S -> S` handlers (`Program.simple`). Larger apps use `Msg` +
   `update` (`Program.of`). Both stay pure.
2. **Layout:** our own flexbox subset, in pure Java, in `lotus.core`, so it is testable headless.
3. **Renderer:** Skia through Skija first, behind the `lotus.render` interface. Our own SDF pipeline can replace it
   later.
4. **Animation:** a separate pure module, `lotus.motion`, that depends on `java.base` alone.

## Views and state

| Rule | Why |
|---|---|
| A view is a plain function that returns a tree. No view classes, no macros | One way to do things; `view(Model) -> Node` |
| A **keyed** retained tree. Children built from a collection must carry a key, and the build fails loudly without one | Makes `diff` correct and cheap, with no bugs from identity by position |
| Local view state by an explicit string key in a scope (`state("open", () -> false)`), never by call order | Identity by call order or line number breaks under hot reload |
| Handlers are **queued** and applied between frames, never while views build | No re-entrancy; fits the single UI thread |
| A state change implies a rebuild; there is no manual `notify()` | No bug class of a forgotten notification |
| Modes are explicit state machines: `sealed` state + pure `step(state, event) -> Effects`, with attempt tokens that drop stale timers and replies | Focus, hover delay and scroll modes stay testable |
| Latest-wins requests: a debounced background query whose stale results are dropped | A ready-made `Cmd` pattern for search boxes |
| Styling is a chained builder (`.padding(16).gap(8).fill(...)`) over immutable values | Matches the combinator skill |

## Animation

| Rule | Why |
|---|---|
| **Animation never runs through view code.** Views state targets; spring tracks advance between frames | Motion at 120 Hz without running `view`, `layout` or `diff` again |
| `Spring(duration, bounce)` analytic tracks, sampled for position **and** velocity at any time; a retarget keeps the velocity | Pure, deterministic, property-testable |
| Per-frame quantities (scroll, drag offset) live outside `view` | Keeps `view` pure and cheap |

## The frame

| Rule | Why |
|---|---|
| Frame phases as types: `view` → `Node` → `measure` → `Measured` → `apply` → `paint`, each accepting only the previous phase's type | The compiler enforces the order |
| Hit test **after** layout and **before** paint | Hover and the cursor are right in the same frame, with no lag of one frame |
| Keyboard dispatch: key contexts, the focus path, capture then bubble; actions are records | A clean, testable keyboard model |
| Focus is an explicit value | Focus as data, not a hidden widget flag |
| Layout cache in two generations (this frame and the last, swapped each frame) | Retention with eviction and no LRU bookkeeping |
| Spatial z-order for batching (order = the highest overlapping order + 1) | A hundred list rows take a few draw calls, not hundreds |
| No allocation in a steady frame; caches bounded in entries **and** bytes | Effective Java Item 6 and the hot-loop rule |
| **Headless first:** render to PNG, dump the tree, script input, on a fixed virtual clock | Agents, CI and machines without a display can verify the UI |

## In Java

| Concern | How lotus-ui does it |
|---|---|
| A handler that changes state | Records are immutable: a handler is `UnaryOperator<S>`, such as `.onPress(s -> s.withOn(!s.on()))`, or it returns `Next<S>` with `Cmd`s |
| Element types | `sealed interface Node` + records |
| Per-frame garbage | Kept small; the JVM's thread-local allocation already acts as a bump allocator; generational ZGC |
| Instance data for a GPU pipeline of our own | Off-heap `MemorySegment` with a `MemoryLayout` (FFM API), reused across frames |
| Hot reload | HotSwap for method bodies; the app's view module reloaded in a new `ModuleLayer` (JPMS) while the state is kept |
| Accessibility | Per-OS bridges through FFM (planned, `lotus.platform`) |
| Text shaping | Skia's paragraph module through Skija |

## Not done

| Idea | Why not |
|---|---|
| Ownership graphs with leases for models and views | Java has GC and immutable records; nothing needs a lease |
| Code generation (derives, annotation processors, reflection) | Plain Java is enough |
| Rebuilding views every frame to animate | Views state targets; tracks move (see Animation) |
| Caching views by index ranges into frame buffers | Fragile; the keyed diff replaces it |
| Vendored, patched window and GPU stacks | Too heavy; we depend on maintained Java bindings (JWM, Skija) and patch only when blocked |
| Web and mobile hosts, scripting | Out of scope for desktop v1 |
| Full-window multisampling per path batch | A known bottleneck; irrelevant while Skia draws paths |
