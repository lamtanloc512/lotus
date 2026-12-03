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
- Per-frame values (scroll offset, drag offset, colours in transition) belong to the runtime, never to `view` or the model. They live in the `Interaction` state, keyed by `NodeId`: motion re-places and repaints, it never re-runs `view`.
- Views declare what may animate: `box.hover(style)` (like CSS `:hover`) and `box.transition(spring)` (background and border colours, interpolated in premultiplied OKLab). The kit uses `Kit.COLORS` for every hover. Every clickable thing gets a hover: use the kit's quiet controls, whose hover is `Kit.hover()` (a veil of the text colour, never `theme.accent()`, which is the window's own grey and shows nothing on it), or `Kit.quiet(box)` for a box that is not a button; `HoverLawTest` fails a press handler with no visible hover.
- Time is data: hosts feed `Tick(now)`; headless time is virtual (`advance`, `idle`), so animation tests are exact. `Interaction.nextFrameAt` says when the picture next changes by itself; hosts draw then and sleep otherwise. Never animate with a timer that mutates state.
- Nothing animates on first mount. Reduced motion (`Interaction.initial(true)`, `-Dlotus.reduceMotion=true`) makes every track jump to its end.
- `box.opacity(x)` draws a box and everything in it as one layer; a `transition` animates it with the colours.
- Coming and going are declared too: `box.enter(Offstage)` draws a box from transparent, offset or scaled to its place when its node id first appears; `box.exit(Offstage)` keeps drawing it as a ghost (the last laid-out box, in `Stage`, drawn over its former siblings inside the nearest box still there) when it is gone from the view, taking no room and no input. Only the drawing moves: layout and the pointer see the box at its place from its first frame. Identity decides what is new, so key what enters (transcript items by item, layers by what they are, a button that swaps by its state), and never key by index when a list's head changes.
- Signs of work are `box.cycle(Cycle)`: `Spin`, `Pulse`, `Shimmer`, periodic in the clock; use `Kit.spinner`, `shimmer`, `pulse`. `nextFrameAt` asks for frames only while a cycling box is visible (in the window and its clipping boxes, not under an opaque later box); `moving()` and `Headless.idle` ignore cycles, since they never end. With reduced motion entering and leaving jump, a spin stands still, a pulse holds its middle and a shimmer is not drawn.
- Tune motion in `lotus.kit.Motion` only (springs, distances, periods); views never write a duration. Tests read motion at a moment from `Headless.dump`'s `layer` and `ghost` lines or `overlay().layerOf(box)`.

## 6. The frame, as types

`view` → `Node` → `measure` → `Measured` → `apply` → `paint`. Each phase accepts only the previous phase's type, so the order is enforced by the compiler.
- Scrolling sits between layout and hit-test: layout ignores it (a `scrollY` column lays its children past its bottom edge), then `Interaction.placed(state, measured)` moves each scrolling box's content up by its offset. Hit-test and paint use the placed tree; the painter clips a scrolling box to its bounds, so hidden content can be neither seen nor clicked. A scrolling box needs a bound: `grow` in a column (growers give space back when the column overflows) or a fixed height.
- Layout is our own flexbox subset in pure Java inside `lotus.core` (no native layout engine). Width flows down; text wraps to the width it gets.
- Rows shrink overflowing children like CSS `flex-shrink: 1`: in proportion to their natural width, never below their min-content width (longest unbreakable run), so long text in a row wraps. Only fixed widths and unbreakable words overflow. Order the losses with `giveUp(rank)`: children of a higher rank give their width back first (down to min-content, then to nothing: give such a box `clip()`, and put the gap in its padding so it goes with it), and a ranked child adds nothing to its row's min-content; the unranked shrink last. A text with `keepEnd()` stays on one line and, when it does not fit, loses its start behind an ellipsis (`Layout.keepEnd`), so a path keeps its file name. A fixed-width panel the user sizes takes `shrinkTo(floor)` so a small window takes width from it, down to the floor, before it squeezes a content panel that keeps its basis; a fixed width alone never shrinks. Such a panel has `grow(0)`, or it shares free room with the content and its splitter follows the pointer at a fraction of its speed.
- Hit-test **after** layout and **before** paint, so hover and cursor are right in the same frame.
- Batch draws by spatial z-order (order = highest overlapping order + 1).

## 7. Input and focus

- Key bindings are data on boxes: `box.onKey("mod-s", msg)`, where the message is the action (a record). `mod` stays symbolic until dispatch: Command on macOS, Control elsewhere, read by the host that runs the program. A key goes to the focused node first, then up its ancestors (bubble); the deepest match wins; with nothing focused only the root listens. No capture phase yet: add one only when a real case needs it.
- Focus is a value: a `NodeId` (the path of keys and indices from the root) in the runtime's state, never a widget flag. Inputs and pressable boxes take focus; Tab and Shift+Tab walk tree order; a focus ring shows only for keyboard focus and text fields (`:focus-visible`). Clicking a button leaves focus where it is (macOS), clicking empty space blurs.
- Text inputs are controlled: the value lives in the model (`ui.input(value, placeholder, Msg::new)`); the runtime owns caret, selection and IME composition (`TextEdit`, grapheme-safe) and adopts whatever value the program keeps after each frame. Typed text arrives as text events from the OS, never from key codes, so layouts, dead keys and input methods (Vietnamese Telex, CJK) work. Editing shortcuts follow the platform (`EditKeys`: ⌥← words and ⌘← lines on macOS, Ctrl+← elsewhere).
- Multi-line text is `ui.editor(text, onChange)`: also controlled, it fills its box, scrolls itself and draws only visible lines. The runtime keeps each editor's caret, undo history and scroll by `NodeId` (key editors by document, so every file keeps its own). The program steers it with data, never calls: `select(range, token)` applies once per token (find, go to line), `onCaret` reports the caret, `marks` highlights. A field or editor with `autofocus` takes focus when it appears. `editor.readOnly(true)` is for text the user may read but not change (a library's source): typing, pasting, composing, deleting, undo and redo do nothing (the keys that change text are not offered, so Tab walks on, and `areaEdited` refuses any text change as the last line of defence), while the caret, selection, Copy, find and command-click work; the program may still replace the text. Syntax colours are `editor.highlight(h)`: a `Highlighter` is pure and works line by line with a carried state; keep one instance per language and theme so the runtime's incremental memo can reuse its work. Lexers name tokens with TextMate scopes (`keyword.control`, `string.quoted`, `comment.line`...) and take their look from a `SyntaxTheme` (`lotus.kit`), never from hard-coded colours, so imported `.tmTheme` and VS Code themes apply. Work that reports as it goes (an agent, a download) is `Cmd.stream(emit -> ..., done)`: each emitted message reaches `update` in order. Dialogs are a `ui.stack(page, layer)`: the top layer takes the presses, and the focus ring of a covered node is not drawn. A menu is data too: `MenuEntry` items drawn by `Kit.contextMenu(anchor, close, entries)` as a stack layer, opened by `onContextMenu(anchor -> msg)`; its Cut, Copy and Paste are `presses("mod-c")`, so the focused field does the work. A splitter is `onDrag(axis, drag -> msg)` (the drag's start and distance; keep the width in the model). Double clicks are `onDoublePress(msg)`. A button that opens a popover is `onPressAt(anchor -> msg)` (`Kit.iconMenuButton` for an icon): the anchor is its place, so `Kit.contextMenu`/`popover` open beside it. A chat box is an editor with `onSubmit(msg)` and `lists(true)`. A code editor's language tools use `editor.squiggles(...)`, `onCaretAt(anchor -> msg)` (open a completion list there), `onHover((index, anchor) -> msg)` (sent after the pointer rests 0.3 s; then index -1 once when it goes where it is neither on the text nor on a box with `onHoverChange`, and -2 when a press or the wheel ends the hover), `onHoverMove((index, anchor) -> msg)` (while a hover is open, each new index the pointer reaches along the text, also coming back from its card) and `captures(Map.of("down", msg, ...))` (keys a popup takes from the editor); `minimap(true)` adds a minimap at its right, which the runtime draws and scrolls on a click or a drag (the pure `MiniScale` maps pointer to scroll for the press, the drag and the band's drawing alike; a drag is held in the editor's `Area` until the button comes up and goes on beyond the strip). What differs from a saved version shows in the gutter: `gutterMarks(List<GutterMark>)` (`GutterMark(from, to, color)` in lines from 0, `to` excluded, `from == to` a point between two lines where lines were removed; the program picks the colours from its theme, so core and render know nothing of git) draws a bar at the gutter's left edge inside the room the numbers leave (3 px, rounded), so the text never moves when marks come and go, a small triangle for a point, and a tick in the minimap; an editor without line numbers or marks is unchanged, and the tree dump lists them as `gutterMarks=from..to=#colour`. Following a name with the mouse is an `Assist` too: `onCommandClick((index, anchor) -> msg)` (the platform's command key held alone, a press and release on one character without selecting; the caret is already there; Control-click on macOS stays the context menu), `onCommandOver((index, anchor) -> msg)` (while the key is held over a character, each new index, then -1 once when the key comes up or the pointer leaves the text) and `link(Optional<TextRange>, look)` (the view's answer: the span underlined in `look`'s colour, with the pointing hand while the key is held over it). The index is the character under the pointer, never past a line's end, in the gutter or on the minimap; deciding what is a name is the program's. The runtime learns the key from `Interaction.Held`, sent by the host with every mouse and key event, so the link appears and goes away with the next key or mouse event, not by polling. An editor that sets none of them ignores the key. A splitter that closes its panel when dragged too narrow keeps working: the runtime holds the drag's handler until the button comes up, so the same drag can open the panel again. Delayed messages are `Cmd.after(duration, msg)` (a notification that hides itself); the runtime keeps the time, so headless tests move it with `advance`. A layer that covers the window but shows little (notifications, a hover card) sets `passThrough(true)` and its cards `passThrough(false)`, like CSS `pointer-events`. A card that must stay while the pointer is on it marks its box `onHoverChange(over -> msg)` (like `mouseenter` and `mouseleave`: sent on pointer moves, true on coming onto the box or anything in it, false on leaving; the program closes the card a grace time after the pointer left both the text and the card, see `Code.HOVER_GRACE`); `maxHeight(h)` with `scrollY()` bounds a tall card, and `wraps()` lets a row's children flow onto further lines (a paragraph of words and styled runs; Lotuspad's hover text is read by the pure `Markdown.read` into blocks and runs, drawn that way). Keep the window's root a stack even with one layer, so a popup opening over the page never moves the page in the tree (editors would lose their state), and put app-wide shortcuts on that root. A rounded panel whose children have their own backgrounds needs `clip()`. A label that must stay on one line (a button's) is `text.noWrap()`, like CSS `white-space: nowrap`: rows never shrink it below its whole width. Icons are data (`ui.icon(Icons.X)`, Lucide paths in `lotus.kit.Icons`), never text glyphs like ▸ or ×. Pictures are `ui.picture(image)` (`Node.Picture`): make the `Image` once with `Image.of(bytes)` where the file is read (a `Cmd`), keep it in the state and pass the same instance to every view, so nothing is read or decoded per frame; layout knows its pixel size from the header and keeps its proportions when one side is free, and `fit(SCALE_DOWN)` keeps a small picture at its own size in a large box. An app that draws its own title bar marks it `dragWindow()` and leaves `WindowOptions.Titlebar.INSET` free for the macOS window buttons; menus are `lotus.api.Menu` items that press the keystrokes the view already binds, so a command has one implementation. Indentation is data too: `editor.indent(Indent)` sets the unit Tab inserts, the characters after which Enter adds a level, and the guide colour; detect a file's unit with `Indent.detect` when it opens. The language's pairs are data as well: `editor.syntax(Syntax)` names the brackets and quotes that close as typed (typing an opener adds its closer before white space, a line end or a closer; a closer over the same closer steps over it; an opener over a selection wraps it; Backspace in an empty pair deletes both); `Syntax.NONE`, the default, changes nothing, and only a single typed character triggers it, never paste, composition or the program's text. With the caret touching a bracket, the runtime marks it and its partner in the editor's `matchStyle` background (`editor.matchStyle(style)`, set by the view from its theme as `marks` is; `Syntax` is language data with no colours, so a view can keep one per language) (`EditorView.brackets`, drawn beside `marks`, never replacing them); ⌃M (macOS) or Ctrl+Shift+\ moves the caret to the partner, and an editor with no brackets leaves that key to the bindings around it. `Syntax.comment` (a line token or a block pair) is what ⌘/ (Ctrl+/) toggles on the touched lines (`TextEdit.toggleComment`); with `Comment.NONE` the key too is left to the bindings around the editor. A window that must not close at once passes a close message to `Desktop.run`; the program quits with a command that calls `Desktop.quit()`.
- Pointer, focus, dispatch and editing are one pure state machine, `Interaction.step(state, event, measured, text, platform) -> Step(state, effects)`, with effects `Send`, `SetCursor`, `Copy`, `RequestPaste`, `TextInputEnabled`. It scrolls too: the wheel moves the innermost box under the pointer that can still move (then its ancestors); unbound ↑ ↓ PgUp PgDn Home End scroll the box around the focus, else under the pointer; Tab scrolls the newly focused node into view; a box anchored at its `END` follows new content while the user is at the end (chats, logs). A press is a down and an up on the same pressable node; moves never send. Hosts perform the effects; they never decide anything themselves.
- The mouse pointer's shape is data, like CSS `cursor`: `lotus.api.Cursor` (`ARROW`, `TEXT`, `HAND`, `RESIZE_COLUMN`, `RESIZE_ROW`, `NOT_ALLOWED`, `CROSSHAIR`, `WAIT`) set with `box.cursor(Cursor)` or `Style.cursor`, inherited by what is inside the box. It is a pure function of the state and the placed frame (`Interaction.cursor(state, placed, text)`, over `Cursors.at`), read again after every event, tick and new frame, so a frame that changes under a still pointer is covered; the host is told through `SetCursor` only when the shape differs from the one it was last told (`Interaction.Reach.shown`), and does every effect of every step (a step that drops its effects leaves the window one shape behind). The nearest node with a cursor style decides; else a text input is the I-beam, an editor's text too (not its line numbers or minimap), a box with `onDrag` shows resize arrows along its axis (unless a pressable lies nearer the pointer), else the arrow; a drag keeps its shape until the button comes up, a selection dragged in a text field stays an I-beam, and holding the command key over a link an editor shows makes the pointing hand. A button is an arrow, as on macOS: a view says `cursor(Cursor.HAND)` for what opens something else (a link). Tests read it with `Headless.cursor()`.
- Rendered text the user may select and copy (a chat transcript, a log) is `box.selectable()` (`Style.selectable`, inherited): the runtime keeps the selection (`Interaction.Sweep`), a drag over texts selects across them in tree order, ⌘C copies, and a press that does not move is still a press, so links and buttons inside work. A paragraph drawn as a row of words keeps each word's trailing space in its text, so the copy has its spaces. Tests drag with `down`/`hover`/`up` and read `Headless.selectedText()` and `clipboard()`.

## 8. Headless first

Every app runs without a window: virtual clock, element-tree dump, scripted input, and (once `lotus.render` exists) render to PNG. Tests and agents verify UI this way. A feature is not done until it is observable headlessly.

The headless host and the window host (`lotus.desktop`) run the same `Loop` and the same `Interaction` machine; only the clock, the command executor, the clipboard and the canvas differ. A script that passes headless (`app.key("tab").type("hi").key("enter")`) means the same keys and clicks work on a real keyboard and mouse. Pass the platform to `Headless.start` so `mod` means the same on every machine. Never put behaviour in a host.

## 9. Design system: Auvyx, through lotus.kit

- Every view styles itself with `lotus.kit`: `Theme` tokens (`background`, `foreground`, `muted`, `primary`, `border`…, `space(n)`, `radiusMd()`…) and `Kit` components (`button`, `card`, `badge`, `status`, `input`, `sidebarItem`, `separator`…).
- **No colour literals, pixel sizes or font names in views.** A new look is a new `Theme`, never edits across views. Sizes are spacing units, and a control's own geometry comes from one table: `Kit.Size` (XS, SM, DEFAULT, LG) gives `kit.metrics(size)` (`Metrics`: height, corner radius, side padding, icon gap, icon and text size), derived from the theme's spacing and type scale and multiplied by its text scale, so the workbench font size grows them all. Buttons of every variant, icon buttons, segments, tabs (`kit.tab`, the shape the others follow: SM is 7 units, a 13 px label, radius md), list rows and chips (`kit.item`), menu rows, toggles and inputs (`kit.input(..., size)`, `kit.framed`) read it, and a law test keeps controls of one size equally tall with one radius and one label baseline. A view never writes a radius or a control height for something the kit has; it picks a `Kit.Size`.
- The default look is the Auvyx components' own (`auvyx-kits`: `components/bundle/tokens.css`, sizes from `base.min.css`), light and dark. Fonts live in the theme: `Fonts.platform()` by default (the OS UI fonts and the OS monospaced font for code, as fallback stacks, nothing shipped, render with `SkiaText.of`), or `Fonts.auvyx()` (Recursive, Cascadia Code, Bricolage Grotesque, bundled by `AuvyxFonts`, render with `SkiaText.withFonts`). Text is placed on CSS half-leading baselines; never nudge a label by hand to centre it. Views read `theme.fonts()`, never a family name.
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
| `lotus.motion` | `Spring`, `Track` (analytic, exact at any moment) | `java.base` |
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
