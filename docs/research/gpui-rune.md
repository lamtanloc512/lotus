# What lotus-ui takes from GPUI and Rune

> Vietnamese reader copy: [gpui-rune.vi.md](gpui-rune.vi.md). Keep both in sync in the same commit.

**Status:** accepted on 2026-12-02. Reflected in the `ui-architecture` skill, `fp-in-java`, `paradigm-choice` and `CLAUDE.md`. Decisions: both handler styles; own flexbox subset in pure Java; Skia (Skija) renderer first; new `lotus.motion` module.

**Sources.** Rune: [`anomalyco/rune`](https://github.com/anomalyco/rune) at `898ec9f` (Dec 2026), read directly: `README.md`, `ARCHITECTURE.md`, `PLAN.md`, `research/01-gpui-zed-warp.md`, `research/06-reactivity-animation.md`. GPUI: taken from Rune's `research/01-gpui-zed-warp.md`, which cites Zed's source at `5447804` (Oct 2026) line by line; Zed's source was not read for this note.

## The two frameworks in one paragraph each

**GPUI** (Zed's editor UI, Rust). App owns every model and view as an `Entity<T>`; views implement `Render` and are re-rendered when `cx.notify()` marks them dirty. Each frame builds a fresh element tree with a Tailwind-style builder (`div().flex().gap_2()`), runs a 3-phase element pipeline (`request_layout` → `prepaint` → `paint`), lays out with Taffy, and draws a flat list of 7 primitive kinds in instanced batches. Keyboard input goes through a dispatch tree of key contexts, actions and focus handles.

**Rune** (Anomaly, Rust; its reference theme `themes/opencode` recreates OpenCode Desktop natively). Views are plain functions `fn view(&State, &mut Cx) -> El` that return a keyed, type-erased element tree; the runtime diffs it by key into a retained tree. Handlers receive `&mut State`, are queued, and run between frames. Animation never re-runs views: views state *targets*, and retained analytic spring tracks move between them. Modal behaviour is explicit state machines (`enum State` + pure `step(state, event) -> Effects`). Every app runs headless, so an agent can render PNGs, dump the element tree and drive scripted input. One instanced 128-byte "uber-quad" SDF shader draws most of the UI.

Rune evaluated GPUI and chose **not** to fork it; its verdict and reasons are in `research/01` §6–7.

## Adopt as is

| Idea | From | Why it fits lotus-ui |
|---|---|---|
| View = plain function returning a tree; no view classes, no macros | Rune | Same as our `view(Model) -> Node`; one way to do things |
| **Keyed** retained tree; key **required** on dynamic children, build fails loudly without one | Rune | Makes `diff` correct and cheap; no positional identity bugs |
| Local view state by explicit string key in a scope (`state("open", () -> false)`), never by call order | Rune | Avoids React hook-order and line-number identity, both break under hot reload |
| Handlers are **queued** and applied between frames, never while views build | Rune | No re-entrancy; fits our single UI thread |
| **No manual `notify()`**: state change implies rebuild | Rune (rejects GPUI's) | GPUI's forgotten-`notify` bug class disappears |
| **Animation never runs through view code**: views state targets; spring tracks advance between commits | Rune (rejects GPUI's per-tick rebuild) | 120 Hz motion without re-running `view`, `layout` or `diff` |
| `Spring(duration, bounce)` analytic tracks, sampled for position **and** velocity at any time; retarget keeps velocity | Rune | Pure math, deterministic, property-testable |
| `Live<T>` values for per-frame quantities (scroll, drag offset) that bypass `view` | Rune | Keeps `view` pure and cheap |
| Explicit state machines: `sealed` state + pure `step(state, event) -> Effects` + attempt tokens to drop stale timers/replies | Rune | Already our `fp-in-java` rule; Rune proves it at scale (focus, hover delay, scroll modes) |
| Latest-wins requests (`Latest<T>`): debounced background query, stale results dropped | Rune | A ready-made `Cmd` pattern for search boxes |
| **Headless mode**: render to PNG, dump the element tree, scripted input, fixed virtual clock | Rune | Lets agents (and CI, and this container without a display) verify UI |
| Capability types between phases (`measure` returns `Measured`; `apply` accepts only `Measured`) | Rune | Type-state in Java: the compiler enforces the frame order |
| Hit-test **after** layout and **before** paint | GPUI | Hover and cursor are correct on the same frame, no 1-frame lag |
| Action + keymap dispatch: key contexts, focus path, capture then bubble | GPUI | Clean, testable keyboard model; actions are records |
| `FocusHandle` as an explicit value | GPUI | Focus as data, not a hidden widget flag |
| Two-generation layout cache (current/previous frame maps, swap each frame) | GPUI | Retention plus automatic eviction without LRU bookkeeping |
| Spatial z-order (`BoundsTree`: order = max overlapping order + 1) for batching | GPUI | 100 list rows → ~3 draw calls instead of 300 |
| Styling as a chained builder (`.padding(16).gap(8).fill(...)`) | Both | Matches our combinator skill; values are immutable |
| Zero allocations in the steady frame, bounded caches (entries **and** bytes) | Rune | Matches Effective Java Item 6 and our hot-loop rule |

## Adapt for Java

| Idea | Rust form | Java form |
|---|---|---|
| Handler mutates state | `on_press(\|s: &mut S\| s.on = !s.on)` | Records are immutable: handler is `UnaryOperator<S>`, e.g. `.onPress(s -> s.withOn(!s.on()))`; it may also return `Next<S>` with `Cmd`s. Larger apps use `Msg` + `update` |
| Type-erased `El` to keep compile times low | boxed builder, no deep generics | `sealed interface Node` + records: already erased, no compile-time cost |
| Per-frame arena for elements | bump allocator cleared each frame | JVM TLAB allocation is already a bump allocator; keep frame garbage small and run **generational ZGC** |
| 128-byte `#[repr(C)]` instance records uploaded to the GPU | `Vec<Instance>` of `Pod` | Off-heap `MemorySegment` with a `MemoryLayout` (FFM API), reused across frames |
| Hot reload | `subsecond` jump-table patching | JVM HotSwap for method bodies; reload the app's view module in a new **`ModuleLayer`** (JPMS) while keeping state |
| Accessibility | AccessKit (Rust) | AccessKit's C API through FFM, or per-OS bridges later |
| Layout engine | Taffy (Rust) | Yoga through LWJGL bindings, or our own flexbox subset in pure Java (testable headless) |
| Text shaping | Parley + HarfRust | Skia's paragraph module through Skija, or HarfBuzz through LWJGL |
| Renderer | own uber-quad SDF shader on wgpu/Metal | Start with Skia (Skija) behind our `lotus.render` interface; an own SDF pipeline can replace it later |

## Drop: does not fit Java (or not needed)

| Idea | Why it exists there | Why lotus-ui drops it |
|---|---|---|
| GPUI's `Entity<T>` + `EntityMap` lease, `Context<T>`, `double_lease_panic` | Works around Rust's single-owner, borrow-checked graphs | Java has GC and immutable records; no lease needed. Rune also rejects it |
| `#[repr(C)]` type-erased `RuntimeCore` with `offset_of!` checks | Avoids monomorphising the runtime per state type | Java generics are erased; one runtime class serves every `S` |
| Proc macros (`#[derive(IntoElement)]`, `#[derive(Model)]`) | Rust codegen | Plain Java; no annotation processors, no reflection |
| Re-render views every frame, animate by rebuilding subtrees | GPUI's immediate-mode heritage | Both Rune and our skills reject it |
| GPUI view caching by index ranges into frame vectors | CPU shortcut | Fragile (Rune lists it under Avoid); keyed diff replaces it |
| Vendored, patched `winit`, `wgpu-hal`, `naga`, AccessKit | Rune owns its whole stack | Too heavy for us now; depend on maintained Java bindings and patch only when blocked |
| Web (WASM) and iOS hosts, Luau scripting | Rune's platform reach | Out of scope for desktop v1 |
| Full-window 4× MSAA per path batch | GPUI renderer detail | A known bottleneck (Rune §6 Avoid); irrelevant while Skia draws paths |

## Proposed changes to lotus-ui

1. **Handlers**: support both inline `S -> S` handlers (small apps) and `Msg` + `update` (large apps). Both stay pure.
2. **Keys**: `Node` gets an optional `key`; children built from a collection must carry one, enforced at build time.
3. **Animation**: a new pure module of spring tracks; `view` sets targets only. `Live<T>` for scroll and drag.
4. **State machines**: add the `step` + `Effects` + attempt-token pattern to `fp-in-java`.
5. **Headless first**: `lotus.core` gets a headless host (virtual clock, tree dump, scripted input) before any window exists; render to PNG once Skija is in.
6. **Frame phases as types**: `view` → `Node` → `measure` → `Measured` → `apply` → `paint`.
7. **New module** `lotus.motion` (pure, `java.base` only), beside `lotus.core`.
