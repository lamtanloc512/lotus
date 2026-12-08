# 90. A reply streaming beside the editor

> Vietnamese reader copy: [0090-streaming-beside-the-editor.vi.md](0090-streaming-beside-the-editor.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Lotuspad stuttered while an agent streamed a reply with the Editor view and the conversation side by side. `FrameBench beside` (a 3,000-line Java file open, the conversation in the right panel, 80 pieces a second) found that the transcript cost what it costs alone, but every frame also built the editor's pane again, laid out its new nodes and worked out its lines, highlights and minimap again, although nothing it shows had changed. A frame allocated 3.4 MB against 1.4 MB for the conversation alone. Each streamed piece was also its own step of `update`, and a step copies the session's items. See [`stability.md`](../research/stability.md), "A reply streaming beside the editor".

## Decision

While only the agent changes, nothing else is done again.

- **Pieces in a row are one step.** `Program` has `joins`: the one message that does what two messages in a row do, if there is one (`Program.withJoins`, `Program.joined`). `Loop.frame` applies a run of messages the program joins as the one message, so the pieces of a stream that came within one frame are one step of `update`, in order. A message that tells of a fault is never joined, and a join that throws joins nothing and is a fault. A program without joins is unchanged. Laws (`JoinLawsTest`): a frame ends where applying its messages one by one ends, in one step per run. Lotuspad joins two pieces of one reply or one thought of one session (`Harness.join`: their texts, one after the other). Law (`StreamJoinLawsTest`, through the whole `update`): the joined message gives the model the two give.
- **The Editor view's text area is drawn from the model without its harness.** `PadView.text` draws the find and other bars, the inline assist's bar and the panes of the editor from `m.harness(PadView.STILL)`, a fixed harness, and keeps the last one drawn: a model that differs only in its harness gives back the same nodes, which layout takes over whole ([ADR 0059](0059-incremental-frames.md)). The key is that model, compared with `equals`, whose fields are the same instances when they did not change. Laws (`TextAreaMemoLawsTest`): drawn from the model or from the model with `STILL`, the text area is the same (it reads nothing of the harness); while only the harness changes, it is the same instance. The sidebar, the activity bar, the title bar and the status bar still read the harness and are built every frame.
- **An editor's view is kept on what it is drawn from.** `Editors.view` gives back the view it drew last for an editor when its laid-out box, node and measurer are the same instances, its `Area` draws the same (equal in everything but `usedAt`, the time it was last on screen) and the minimap offset, focus, caret blink and pointer are equal; else it works it out (`Editors.draw`). It keeps one view per editor for 32 editors. Law (`EditorViewMemoLawsTest`): after any run of typing, keys, wheel, pointer moves and time, the kept view equals the one worked out afresh.

`FrameBench beside` at 2,000 items, recorded paint as the macOS host does, medians of two runs: a streamed frame 3.49 and 3.64 ms before, 2.03 and 1.39 ms after; 3.4 MB allocated a frame before, 1.6 MB after. The conversation alone is unchanged. The full table is in `stability.md`.

Not done here: `Session.apply` still copies the session's items for each step, now once a frame instead of once a piece. The painter still records the editor's drawing every frame; the render thread replays it on the GPU.
