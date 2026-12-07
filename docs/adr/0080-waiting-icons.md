# 80. Waiting icons as flipbooks

> Vietnamese reader copy: [0080-waiting-icons.vi.md](0080-waiting-icons.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted

## Context

The agent's live line showed one sign of work: a ring turning ([ADR 0002](0002-animation.md)). The user wanted waiting
icons with some life in them (dots circling and growing in turn, a star twinkling, a wave), one to choose or a
different one each turn. `Spin`, `Pulse` and `Shimmer` move a whole box by one number; none can move parts of a
drawing against each other, and each asks for a frame at every refresh while it is visible.

## Decision

- **`Cycle.Frames(frames, period)`** in `lotus.api`: a flipbook of `Drawing`s, one round per `period`, each shown for
  `step() = period / frames.size()`. Like the other cycles it is a style on any box, periodic in the clock from its
  zero: the page at `now` is `floor(now / step) mod n` (`Stage.frame`), so two flipbooks of one period and count turn
  their pages together. With reduced motion it shows its first drawing and asks for no frame.
- **Frames only when a page changes.** `Interaction.nextFrameAt` asks for `now` while a `Spin`, `Pulse` or `Shimmer` is
  visible, as before; when only flipbooks are, it asks for the earliest next page change (`Stage.nextChange`, computed
  from the same `floor(now / step)` so it names exactly the page change: never a moment before it, and never one
  after it, since the rounded page start `(k + 1) * step` is moved double by double onto the first instant of the next
  page; `StageLawsTest.theNextChangeIsNeverPastThePageTurn` keeps the case macOS CI found). The steps of the visible
  cycles are found once per laid-out frame (`Measured.cycling`), and a one-page flipbook asks for nothing.
- **Drawn by the painter, fitted in the box.** The overlay's `Stage.Layer` carries the page (`Stage.Page`: its index
  and drawing), drawn after the box and its children and before a shimmer, centred and scaled to fit
  (`Layout.fit`). `Headless.dump` writes `frame=i` on the box's `layer` line and `frames=n` on its node.
- **`lotus.kit.Spinners`**: seven kinds as pure functions of a moment in their round, sampled into frames 16 units
  square in one colour and fainter shades of it: `ORBIT` (four dots circling, larger and stronger near the top),
  `SPARKLE`, `WAVE`, `EQUALIZER`, `MOON`, `BRAILLE` and `BLOB`. Their periods are in `lotus.kit.Motion`. Frames are
  remembered per kind and colour (32 entries), so every view hands the runtime the same instance.
  `Kit.spinner(kind, size, color)` is the box, a `PROGRESS` named "Loading" like the ring.
- **Lotuspad's `agent.spinner` setting** (Agent page, Conversation): a kind, `ring` (the old turning ring, muted), or
  `random`; the default is `orbit`. The icon takes the look's primary colour. `random` picks a kind from the
  session's id and the place of the turn's request (`GitAiSettings.spinner`, reading back only to that request), so
  it holds through a turn and changes with the next, with no state kept.

## Consequences

- A sign of work made of drawings costs one parse of its paths (the painter's path cache) and a frame per page, not per
  refresh. On the live line the label still shimmers, so the window still draws at every refresh while the agent
  works (`SpinBench` in `docs/research/stability.md`).
- A new waiting icon is a function in `Spinners` and its period in `Motion`; the setting lists every kind.
- Laws: `StageLawsTest` (a page is periodic, held until the next change, the same for two flipbooks, the first with
  reduced motion), `StageTest` (only flipbooks: the next frame is the next page change), `LayerPaintTest` (the page of
  the moment drawn in the box), `SpinnersTest`, `GitAiSettingsLawsTest` (the kind named, the ring, random held
  through a turn).
