---
name: ui-architecture
description: The lotus-ui runtime model, adopted from GPUI and Rune and adapted to Java 25. Use when writing views, handlers, keys, the Model-Update-View loop, state machines, animation, input dispatch, focus, the frame pipeline, the headless host, or anything in lotus.core, lotus.motion or lotus.render. Keywords - view, Node, Ui, key, Keyed, handler, Update, Msg, Program, Next, state machine, step, attempt, spring, Live, frame, measure, hit test, action, keymap, focus, headless.
---

# UI architecture (from GPUI and Rune)

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.
> Background and sources: [`docs/research/gpui-rune.md`](../../../docs/research/gpui-rune.md).

## 1. Views and handlers

A view is a pure function `(S state, Ui<M> ui) -> Node<M>`. `M` is the message type a handler produces. `Ui<M>` is a stateless, typed factory: it fixes `M` once so every builder call infers correctly.

Two handler styles, both pure:

| App size | `M` | Handler | Update |
|---|---|---|---|
| Small | `Update<S>` (an `S -> S` function) | `ui.button("+", s -> s.withCount(s.count() + 1))` | `Program.simple(init, view)` applies the function |
| Large | an app `sealed interface Msg` | `ui.button("+", new Inc())` | `Program.of(init, view, update)` with `update(S, M) -> Next<S, M>` |

```java
static Node<Msg> view(Model m, Ui<Msg> ui) {
    return ui.column(
        ui.text("Count: " + m.count()).fontSize(24),
        ui.row(ui.button("-", new Dec()), ui.button("+", new Inc())).gap(8)
    ).gap(8).padding(16);
}
```

Handlers are **queued** and applied between frames, never while views build. There is **no `notify()`**: a new state means a rebuild.

## 2. Identity and keys

- Identity = parent path + key. A static child is identified by its position; a child built from a collection **must** have a key.
- The only way to build children from a collection is `ui.each(items, keyFn, rowFn)`, which returns `List<Keyed<M>>`. Container factories accept either static children (varargs) or a keyed list, so an unkeyed list does not compile.
- Duplicate keys among siblings fail at construction with an exception naming the key.
- Local view state (later) is addressed by an explicit string key in its scope, never by call order or source line.

## 3. Effects

`update` returns `Next<S, M>`: the new state plus a `Cmd<M>`. A `Cmd` only describes work; the runtime runs it on a virtual thread and feeds the result back as `M`. `Cmd` is a monoid (`none()`, `batch`). Latest-wins requests (debounced search) are a `Cmd` variant that drops stale answers.

## 4. State machines

Behaviour with modes or phases (hover delay, drag, press repeat, IME composition, retries) is an explicit machine:
- one `sealed interface State` whose records carry only the data valid in that phase;
- one pure `step(State, Event) -> Step<State, Effect>` that returns effects instead of performing them;
- timers are events: a timed state stores its `Attempt` token; an answer whose attempt the state no longer holds changes nothing.

No clusters of booleans, nullable fields and timestamps whose combinations encode the mode.

## 5. Animation never runs through view code

- `view` states **targets** (a colour, a size, a position). The runtime animates from the presented value to the target with an analytic spring track in `lotus.motion`.
- `Spring(duration, bounce)`: sample position **and** velocity at any time; retargeting keeps velocity.
- Per-frame values (scroll offset, drag offset) are `Live<T>` bindings read by the runtime, not by `view`.
- Nothing animates on first mount. Reduced motion is applied by the runtime.

## 6. The frame, as types

`view` → `Node` → `measure` → `Measured` → `apply` → `paint`. Each phase accepts only the previous phase's type, so the order is enforced by the compiler.
- Layout is our own flexbox subset in pure Java inside `lotus.core` (no native layout engine). Width flows down; text wraps to the width it gets.
- Rows shrink overflowing children like CSS `flex-shrink: 1`: in proportion to their natural width, never below their min-content width (longest unbreakable run), so long text in a row wraps. Only fixed widths and unbreakable words overflow.
- Hit-test **after** layout and **before** paint, so hover and cursor are right in the same frame.
- Batch draws by spatial z-order (order = highest overlapping order + 1).

## 7. Input and focus

- Keyboard input resolves to **actions** (records) through a keymap with key contexts; dispatch walks the focus path, capture phase down then bubble phase up.
- Focus is a value (`FocusHandle`), not a hidden widget flag.
- The pointer is a pure state machine (`Pointer.step(state, event, measured) -> Step(state, effects)`): a press is a down and an up on the same pressable node; moves never send; the cursor is a hand exactly over pressables. Hosts perform its effects; they never hit-test on their own.

## 8. Headless first

Every app runs without a window: virtual clock, element-tree dump, scripted input, and (once `lotus.render` exists) render to PNG. Tests and agents verify UI this way. A feature is not done until it is observable headlessly.

The headless host and the window host (`lotus.desktop`) run the same `Loop` and the same `Pointer`; only the clock, the command executor and the canvas differ. A script that passes headless means the same clicks work under a real mouse. Never put behaviour in a host.

## 9. Design system: Auvyx, through lotus.kit

- Every view styles itself with `lotus.kit`: `Theme` tokens (`background`, `foreground`, `muted`, `primary`, `border`…, `space(n)`, `radiusMd()`…) and `Kit` components (`button`, `card`, `badge`, `status`, `input`, `sidebarItem`, `separator`…).
- **No colour literals, pixel sizes or font names in views.** A new look is a new `Theme`, never edits across views. Sizes are spacing units: `theme.space(9)` is a 32 px control.
- The default look is the Auvyx components' own (`auvyx-kits`: `components/bundle/tokens.css`, sizes from `base.min.css`), light and dark. Fonts live in the theme: `Fonts.auvyx()` (Recursive, Cascadia Code, Bricolage Grotesque, bundled by `AuvyxFonts`, render with `SkiaText.withFonts`) or `Fonts.platform()` (the OS UI fonts, nothing shipped, render with `SkiaText.of`). Views read `theme.fonts()`, never a family name.
- Every text/surface pair keeps 4.5:1 contrast in both themes; a test enforces it. A component that needs a colour the theme lacks means the theme needs a token, not the component a literal.

## 10. Performance rules

- Zero allocations in the steady frame on hot paths; reuse buffers (off-heap `MemorySegment` for GPU instance data).
- Every cache is bounded in entries **and** bytes. Per-frame caches use two generations (current, previous) swapped each frame.
- An idle window draws nothing. No file I/O on the UI thread.
- Run with generational ZGC.

## 11. Modules

| Module | Holds | Depends on |
|---|---|---|
| `lotus.api` | `Node`, `Ui`, `Style`, `Cmd`, `Next`, `Program`, `Result` | `java.base` |
| `lotus.motion` | springs, tracks, `Live<T>` | `java.base` |
| `lotus.core` | runtime, keyed diff, flexbox layout, state machines, headless host | `lotus.api`, `lotus.motion` |
| `lotus.kit` | Auvyx design system: `Theme`, `Type`, `Kit`, `AuvyxFonts` | `lotus.api` |
| `lotus.render` | Skia (Skija) renderer behind an interface | `lotus.core` |
| `lotus.desktop` | JWM window host: device pixels to logical, events to `Pointer`, frames on demand | `lotus.render` |
| `lotus.platform*` | what JWM lacks: IME, accessibility per OS | `lotus.core` |

## Review checklist

- [ ] Views take `(state, ui)` and are pure; handlers produce `M` values or `S -> S` functions.
- [ ] Children from collections go through `ui.each` with a key.
- [ ] No `notify`, no re-running `view` to animate.
- [ ] Modes are state machines with a pure `step` and attempt tokens.
- [ ] The new behaviour is visible in the headless host (tree dump or script).
- [ ] Views use `lotus.kit` tokens and components only: no colour literals, raw pixel sizes or font names.
