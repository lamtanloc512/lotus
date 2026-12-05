# 72. Drawing that does not wait for the program

> Vietnamese reader copy: [0072-compositor.vi.md](0072-compositor.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted (2026-12-05); step 1, scrolling as a translation, done
- **Context:** On macOS the UI thread runs update, view, layout and the `Interaction` step, then records one flat `Picture`. The `lotus-render` thread only replays it ([ADR 0070](0070-render-thread.md)). When update, view or layout is slow, nothing on screen moves: a scroll in flight, the springs, the caret, spinners and shimmers all stop until the next picture is recorded. The render log on a Mac showed these stalls:
  - `Changes.StatusRead`: view 271 ms and layout 303 ms, one frame of 678 ms.
  - `Workspace.Restored`: update 57 ms, view 40 ms and layout 53 ms.
  - `Harness.PickSession`: about 270 ms of layout.
  - The first heavy frames: 80 to 180 ms.

  The goal is that motion keeps the display's rate while the program works, input still reacts, and every behaviour stays the same and can be tested headless. Two directions were weighed. A: a compositor, where motion is drawn on the render thread from retained layers. B: a model thread, where update, view and layout leave the UI thread.

## What the measurements say

- **Most of the stalls are costs that should not exist.** A view of 271 ms or a layout of 303 ms after a git status breaks the [performance](../../.claude/skills/performance/SKILL.md) rules, whichever thread pays for it. The same shape shows on Linux in `FrameBench folder`: toggling a panel over 4,000 files costs a view of 37 ms and a layout of 33 ms.
- **A cost in the view is paid on every frame.** `FrameBench editor` found the Lotuspad view at 170 to 190 ms on every frame of a 2 MB file, while scrolling as well as typing, because `Runnables` read the whole file each time. It is now 2 ms while scrolling ([stability](../research/stability.md)).
- **What the user sees freeze is motion.** That means a fling still settling, a spinner or shimmer shown while something loads, a fade, and the caret's blink. Each is already a pure function of time: an analytic `lotus.motion.Track` or a `Cycle` in the `Interaction` state.
- **Input during a stall is a second, rarer need.** A press or a key during a 300 ms layout waits for it. Only B removes that wait, and B also moves the cost of every slow frame onto the program's thread rather than removing it.

## Decision (proposed)

Do A in four steps, each shipped and measured on its own. Fix the measured slow frames at their cause. Leave B out unless the measurements after A still show input waiting.

**1. Scroll as a translation** (the part [ADR 0059](0059-incremental-frames.md) left undone).

- `Interaction.placed` no longer copies the laid-out tree with every scrolling box's content moved (`Scrolling.apply`). The frame keeps the laid-out tree and a map of offsets by `NodeId` (`Offsets`).
- The painter translates when it enters a scrolling box. Hit-testing, the cursor, focus and the reveal of a box subtract the offset when they descend into one.
- Rectangles the program sees, such as anchors for menus, carets and tooltips, are mapped to the screen by one function, `Offsets.screen(id, rect)`.
- A wheel step then changes a number, not a tree.

**2. Boxes placed relative to their parent** (`Layout` keeps each box's position inside its parent).

- A box that only moves, because a panel above it grew, the window changed size or a sibling was added, keeps its instance and everything inside it.
- Absolute rectangles are worked out once per `Measured`, in the walk that builds its `Index`, for the code that needs them.
- `LayoutReuseLawsTest` keeps its laws, and gains one: a subtree that only moved is the same instance.
- *Measured first (2026-12-05).* A layout that took over a moved box as a translated copy did not change `FrameBench`: toggling the panel over 4,000 files laid out in 35 to 42 ms either way, because the view built every node anew, so there was nothing to take over. The step goes with step 3, where a retained picture needs the instances to survive a move; until then the view keeps unchanged parts as the same instances.

**3. A scene of retained parts, composed by one pure function.**

- The overlay and the placed tree become a `Scene`, a tree of parts:
  - a `Picture` part, recorded once;
  - a `Scroll` part, which clips and translates by a scroll track;
  - a `Moving` part, which applies opacity, offset, scale and turn tracks: a `Stage.Layer`;
  - a `Cycling` part, a spin, pulse or shimmer;
  - a `Blink` part, for the caret.

  Each moving part holds the tracks that drive it, as values sampled at any time.
- `Compose.draw(scene, t, canvas)` draws a scene at time `t`. Each part's picture is recorded only when its boxes or its runtime styles change. A part whose subtree is the same instances keeps its `Picture`.
- Every platform composes. Windows and Linux do so on the UI thread at first, as now, so there is one way to draw.

**4. The render thread composes on macOS.**

- `MetalLayer` and `Presenter` take a `Scene` instead of a `Picture`.
- While the newest scene moves at time `t`, the render thread composes it on every refresh, sampling its tracks at the refresh's time. `Compose.movingAt(scene, t)` agrees with `Interaction.nextFrameAt`.
- The UI thread records a new scene only when content changes or input retargets a track. A wheel step, a drag or a click on the scrollbar sends a new track. JWM's display link rests as before once nothing moves.
- **A scroll past what was recorded stops at its edge.** A windowed column ([ADR 0061](0061-windowed-transcript.md)) holds a view's height beyond what shows on each side. A fling while the UI thread is blocked therefore runs up to that edge, then waits for the next scene there. It never shows empty space as content.

**Fixing the slow frames** goes beside these steps, as performance work:

- `Changes.StatusRead` and the folder panel: tints per row, and a windowed list of rows like the transcript's. *Done for the panel (2026-12-05):* each row is kept on what it reads (`PadView.RowKey`), the rows are a windowed column, and a windowed column lays out the run on to a row that asks to be revealed.
- `Harness.PickSession`: a session's transcript is laid out windowed from its first frame.
- `Workspace.Restored`.

Each fix is measured with the render log on a Mac and with `FrameBench` here.

**Why not B now.**

- **Controlled inputs.** Fields and editors take the program's value after each frame ([ADR 0017](0017-keyboard.md)). With a lagging model, a value from an older state would have to be rebased under the text typed since, IME composition included. That is a merge on every keystroke.
- **Stale trees.** A press or a key would be dispatched against a tree the model has already replaced. Its message could name a row that is gone, which every handler would have to tolerate.
- **Ordering and determinism.** `Cmd` results would race with frames. The headless host would run the model inline, so a test could no longer show the threaded order.
- **Memory.** Two trees would be alive at once.

B stays possible later. A's scene is exactly what the UI thread would keep drawing while a model thread works. B is proposed again only if, after A and the fixes, the render log shows input waiting more than 50 ms in ordinary use.

## Laws (each a jqwik property, headless)

- **Same pixels.** For any state and time `t`, composing the scene at `t` gives the pixels that today's single-threaded painter gives for that state after `Tick(t)`. The two raster PNGs compare equal, over generated trees with scrolling boxes, layers, cycles and a focused field.
- **Translation equals the copy.** Hit-testing, the cursor, reveal and painting with offsets give what they give on the tree that `Scrolling.apply` copies. `Scrolling.apply` stays in the tests as the oracle.
- **Relative placement equals absolute.** Every box's rectangle on screen is the one the absolute layout gives. A subtree that only moved keeps its instances.
- **Unchanged parts are not recorded again.** A part whose boxes are the same instances, with the same runtime styles, keeps the same `Picture` instance in the next scene.
- **The render thread samples what the runtime holds.** For every track in a scene, its value at `t` equals the `Interaction` state's value at `Tick(t)`: scroll offset, layer opacity, offset, scale and turn, cycle phase, and caret visibility.
- **Motion does not wait.** With a fake clock and a fake layer, as in `PresenterLawsTest`, and no new scene for N ms, a frame is presented on every refresh while `movingAt` holds, and none after.
- **A scroll never leaves what was recorded.** A composed offset stays inside the extent its part recorded.

## Measured before and after (each step)

- **Here:** `LongBench frames` at 500 and 2,000 items, `SpinBench`, and `FrameBench` (`editor`, `folder`, `resize`, `transcript`), with a JFR of the UI thread.
- **On a Mac:** the render log's refreshes without a present while something moves, its slow-record lines, and the scripted resize ("Resizing the window" in [stability](../research/stability.md)). The macOS numbers can only be taken there.

## Consequences

- Motion is drawn by the render thread from values, so a stall in the program no longer stops a scroll, a spinner or a fade.
- Input still waits for a slow frame, as now. The fixes make those frames short instead.
- Steps 1 and 2 change what the frame holds: offsets, and positions relative to the parent. Every reader of the placed tree moves to `Offsets.screen` or the `Index`'s rectangles, one module at a time, behind the oracle laws.
- The painter becomes a recorder of parts. `Snapshot` and the tests keep drawing a whole frame, by composing at one time.
