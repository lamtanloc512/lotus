# 143. A typed key costs what it changes

> Vietnamese reader copy: [0143-a-typed-key-costs-what-it-changes.vi.md](0143-a-typed-key-costs-what-it-changes.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** In Lotus Studio's editor a typed character allocated about 1 MB at 300 lines,
  1.2 MB at 3,000 and 2.5 MB at 20,000 (`StudioBench`). With 2,000 inlay hints and 1,500 classed
  names it cost 2.8 MB. A JFR allocation profile showed where the bytes went:
  - The bench's fake language server turned the whole rope into a `String` on every change. That was
    the only part that grew with the file. `LspClients` sends an incremental server only the edit,
    off the UI thread.
  - `Studio.look()` made a new `Theme` on every call. Every view that keeps nodes by the theme's
    identity therefore dropped them on every frame. The folder panel's row cache (16,384 rows)
    missed on every row.
  - The window's key bindings cost about 200 KB a frame. Each binding searched the command list,
    wrote its keys out again, and copied the handler list through `Box.onKey`. That made the work
    quadratic in the number of bindings.
  - Each `Style` setter made two objects of 46 fields, a builder and the style. This was the largest
    allocation site.
  - The activity bar, the tab pills and the page shown when no file is open were rebuilt on every
    frame, though nothing they show had changed.
  - With decorations on, every edit placed every hint and mark again, rebuilt every inlay and paint,
    and scored each mark's scope against every rule of the syntax theme.

## Decision

**What does not change is drawn once and handed back as the same instance.**

- `Studio.look()` remembers the last look it made from a base look, fonts and scale.
- `ActivityBar` keeps its last bar by theme, page and change count. `PaneView` keeps each pill by
  what it shows, in an LRU of 512 that is cleared when the theme changes. `StudioView` keeps its
  no-file page by theme.
- `AppKeys` holds the window's key handlers. It resolves the key map once per keymap instance
  through `CommandRegistry.bound`, a lookup by id. It keeps each `Handler.OnKey` while that
  binding's message stays the same, and returns the same list while no message changes. The root
  box is built once with all its handlers.

**`Style` makes one object per call.** A setter is a copy constructor with one field replaced.
`combine` is a constructor that takes each field from the right side when set, and combines hover,
active and access as before. The fields stay final.

**Decorations are carried through an edit, not drawn again.**

- `Paints.moved(from, to, shift)` carries paints through an edit by copying three arrays.
- `DecorView.carried` takes the last drawing on to an entry that holds exactly that drawing's hints
  and marks after the edit. It checks this position by position, without allocating. The inlays
  before the edit keep their instances. Anything else is drawn anew.
- The styles of scopes are kept per syntax theme and root scope.

**The bench's fake server keeps the rope** and turns it into text only when a test reads it.

`DisplayMap` stays as it was. Without wrapping it is the identity whatever the inlays. With
wrapping, its incremental path compares inlays without allocating and copies its row arrays. Carrying
inlays inside `lotus-api` without the O(inlays) list that `Inlay` positions need would change the
editor's API. This ADR does not do that.

## Consequences

`StudioBench`, typed character, median time and allocation per step, before and after:

| Case | Before | After |
|---|---|---|
| 300 lines | 3.4 ms, 964 KB | 0.71 ms, 473 KB |
| 3,000 lines | 2.8 ms, 1,201 KB | 0.88 ms, 477 KB |
| 20,000 lines | 3.6 ms, 2,570 KB | 1.03 ms, 510 KB |
| 3,000 lines, server ready, decor off | 6.3 ms, 1,640 KB | 1.2 ms, 699 KB |
| 3,000 lines, decor on | 7.9 ms, 2,817 KB | 1.3 ms, 999 KB |

A caret move went from about 900 KB to 400 KB.

What remains:

- With decorations on, an edit still costs O(hints + marks) in small objects:
  `Decorations.Entry.moved` and the inlays after the edit.
- Each frame rebuilds the window's other views, such as the status bar, the toolbar and the editor
  node.
- A served file costs about 230 KB more per key than one with no server.

**Laws:**

- `PaintsLawsTest`: `moved` equals `Paints.of` of the paints moved one by one.
- `DecorViewLawsTest`: a drawing carried through an edit equals one drawn anew; a fresh answer is
  not carried.
- `CommandRegistryLawsTest`: `bound` is the bindings of registered commands in key map order, and
  `keys` is `bound` asked of the state.
- `AppKeysLawsTest`: the handlers are the registry's keys, the same list while their messages stay;
  the root adds Escape, ⌘↩ and the chord handler after them.
- `AccessLawsTest` and the `Style` monoid tests hold the new `combine`.
