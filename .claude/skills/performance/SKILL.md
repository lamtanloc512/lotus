---
name: performance
description: Rules that keep lotus-ui and Lotuspad fast however long a session runs - per-step cost flat in the tree's size, reuse by node identity, caches sized to the working set, no I/O in views, bounded buffers, no allocation in hot loops, and measuring with LongBench before and after. Use when writing or reviewing anything that runs per frame, per event or per streamed message - views, Interaction, Layout, Scrolling, Index, caches, memos, process output, transcripts. Keywords - performance, lag, frame, hot path, cache, memo, LRU, allocation, streams, boxing, long session, benchmark, LongBench, JFR.
---

# Performance: cost that stays flat

> Vietnamese reader copy: [SKILL.vi.md](SKILL.vi.md). Keep both in sync in the same commit.

The test for every change: **does one step, one frame or one streamed word cost more when the session is ten times
longer?** If yes, it is a bug, even when today's numbers look fine. Each rule below names a real fault that made a
2,000-item session take 60 to 80 ms a frame (see `docs/research/stability.md`, "Long sessions", and ADR 0059).

## 1. One walk per laid-out tree

- Never walk the whole placed tree on a step, a tick or a pointer move. What the runtime looks for on every step
  belongs in `Index` (built once per `Measured`, `Measured.index()`); a later step visits only the boxes it lists.
- A new kind of box the runtime must find (a grid told its size, a box that reveals) is a new list in `Index`, not a
  new walk in `Interaction`.
- A step that changes nothing returns early (`settled`, fast paths in `refresh`) and allocates nothing.

## 2. Reuse by identity

- `Layout.measure(tree, viewport, text, previous)` takes over every box whose node is the **same instance** as last
  time. So a view returns the same `Node` instance for a part whose inputs did not change: memoize the part on what it
  reads (`HarnessView.PARTS`, `PartKey`).
- A memo key compares large values by identity (`Same`), never by deep `equals` over a transcript.
- A record that copies its collections on construction (`List.copyOf`, `Map.copyOf`) gives a new identity each time:
  intern it where it is read (`lastChanges`), or the memo misses on every frame.
- Equal state draws nothing: `Loop.frame()` returns early when state, fault and staleness are unchanged.
- A list that grows with the session places only what is near the view: a windowed column (`windowed()`, ADR 0061). Placed boxes, the `Index` and every runtime step (tick, move, wheel, refresh) then cost the same at 500 items and at 8,000.
- A tree transform returns its input when nothing changes below it (`Scrolling.shift` keeps unmoved boxes), so
  structure is shared, not copied.

## 3. Caches sized to the working set

- A view draws every item in order each frame. An LRU smaller than the item count then **misses every lookup**
  (cyclic access). Size a per-item cache to the longest session (8,192 entries) and bound it by characters or bytes
  as well (`Memo(entries, weight)`).
- Every cache, map and list that grows with use has a bound: entries **and** bytes. A map keyed by file, thread or
  request is an LRU with a cap (`CodexServer.known`, 256).
- A cache read per frame must hit; check its hit rate in `LongBench` at 2,000 items.

## 4. No I/O and no blocking in views or updates

- A view never calls `Files.*`, starts a process or reads a clock it does not get from state. What a path holds is
  looked up once and memoized (`HarnessView.held`), and the disk work is a `Cmd`.
- Encoding, saving and parsing big things run off the UI thread (`Cmd.perform` on virtual threads).

## 5. Bounded buffers for anything outside

- Output of a process, a log, a stream from a server: keep a head and a tail (`Captured`) or a ring of shared chunks
  (`OutputTail`), and count what was cut. Never `readAllBytes` or an unbounded `StringBuilder` on something a command
  prints.
- An append copies only the new bytes; never rebuild the whole buffer per chunk.

## 6. Hot loops allocate nothing they can avoid

- No streams in per-node code (`HitTest.pressable` used one per box: 670 MB in a profile). Use a plain loop.
- No boxing: `Map<K, Float>.getOrDefault(id, 0f)` allocates a `Float` on every call. Read with `get` and test for
  `null`.
- No `List.copyOf(path)` per node. Share structure: a path that extends its parent's (`FocusTree.Trail`), a linked id
  (`NodeId.child`).
- Allocate the copy only when something differs (copy-on-first-change), and return the input when nothing did.

## 7. Measure before and after

- A change to a view, `Interaction`, `Layout`, `Scrolling`, `Index`, `Loop`, a cache or a buffer is measured with
  `LongBench` (in `lotus-pad`'s tests; `frames` at `-Dbench.items=500,2000`) before and after, and `SpinBench` when it
  touches animation. Write the numbers in `docs/research/stability.md` (both languages).
- To find the cost, record JFR (`-XX:StartFlightRecording=settings=profile`) and sum `jdk.ExecutionSample` and
  `jdk.ObjectAllocationSample` by their first `lotus.` frames. Fix the biggest line, then measure again.
- A container's CPU is noisy: run twice, compare medians and allocation per call, not one p95.

## Review checklist

- [ ] Nothing new walks the whole tree per step; what the runtime needs per step is in `Index`.
- [ ] An unchanged part of the view is the same `Node` instance next frame (memo on what it reads, identity keys).
- [ ] No memo key rebuilt per frame; copied collections are interned.
- [ ] Every new cache or map is bounded in entries and bytes, and big enough for a 2,000-item session.
- [ ] No `Files.*`, process or blocking call in `view` or `update`.
- [ ] Output from outside is bounded (head and tail, ring, cap).
- [ ] No stream, boxing or per-node copy in a per-node loop; unchanged input is returned as is.
- [ ] `LongBench` numbers before and after are in `stability.md` (en and vi).
