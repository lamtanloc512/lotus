# Stability: crashes, timeouts and hangs (2026-12-04)

> Vietnamese reader copy: [stability.vi.md](stability.vi.md). Keep both in sync in the same commit.

The owner reported that Lotuspad "often crashes, times out, and hangs". They run the packaged macOS app (Metal, JWM) on a large multi-module Maven project (ezyfox-server), with jdtls from Homebrew and the Codex backend with sub-agents. This note lists the evidence, what was measured, what changed, and what is still unknown.

## Evidence

1. **One exception froze the window for good.** `~/Library/Logs/Lotuspad.log` held 527 copies of `IllegalArgumentException: width must be finite and >= 0`, thrown from `Editors.minimap` inside `Interaction.overlay` inside `Host.paint`, once per frame, on Dec 2. The bug itself was fixed by 56d90ee. The lesson is the failure mode: one exception in view, layout, overlay or paint was thrown on every frame, nothing was drawn, and the user was told nothing. The log had no timestamps on exceptions, and since that fix it holds no Java exception at all, so whatever hangs today leaves no trace.
2. **An 8 s hang in text shaping.** `/Library/Logs/DiagnosticReports/Lotuspad_2026-12-02-210609_*.hang`: the main thread was unresponsive for 8 s, CPU-bound in Skia's `Shaper.shape` → `ParagraphImpl.layout` → `FontMgrRunIterator` → ICU `ubrk_open`, with a 1.5 GB footprint.
3. **Language servers.** Every LSP request waited 10 s (`TIMEOUT_S`), nothing was ever cancelled, and the pointer starts several questions per rest (hover, link probe, highlights). jdtls's `language/status` and `language/eventNotification` were ignored, so LSP4J logged 290 and 55 "Unsupported notification method" warnings.
4. **Agent backend.** `CodexServer.call` said "Codex did not answer <method>" after 60 s.
5. **Disk writes.** A `java` process wrote 34 GB in 10 h on Dec 3 (`java_2026-12-03-134914_*.diag`), running from the owner's SDKMAN JDK.
6. **A menu crash.** `~/Library/Logs/DiagnosticReports/java-2026-12-02-202241.ips` is a SIGABRT in `-[NSApplication setMainMenu:]` → `-[NSMenu _setMenuName:]`, from a development run.

## What was measured, and what changed

### Faults (evidence 1)

Nothing that throws stops the loop any more. `Loop` turns every throw into a `lotus.api.Fault`:

- An `update` that throws keeps the state from before the message, and its work never starts.
- A view or layout that throws keeps the last good tree on screen. `Loop.stale()` says so, and the window draws a line along its bottom.
- A command that throws past its `Result` (an `Error`, its outcome function, a null message) sends nothing.

The host logs each fault through `Report`. The first time it logs the whole stack, then one line on the 2nd, 4th, 8th... time, then the stack again after 60 s of quiet. Lotuspad shows it as one error toast with Copy details. The window host also survives an input step, an overlay or a paint that throws: it draws the last good overlay, or a plain error surface. `Report.catchUncaught()` logs every thread that dies.

A dev run with a view that throws on every other state logged the stack once and "again, 2 times", "again, 4 times", and the window kept drawing the good states. Before, the same program threw on every frame and drew nothing.

Laws in `FaultLawsTest` cover this: for any script of messages with failing updates and views injected at random steps, the loop keeps answering and its state is the last good one.

### The UI thread's time (new)

`Watchdog` times every phase on the UI thread. When one piece of work passes 250 ms, it logs the thread's stack with the phase and the message's class, again every 5 s while the stall lasts, and once more when it ends. Commands slower than 3 s are logged, and a table of where the time went is logged at exit.

A 25 s idle launch on a copy of ezyfox gave this table:

| phase | count | mean ms | max ms |
|---|---|---|---|
| frame | 101 | 1.86 | 34.8 |
| event | 115 | 0.21 | 14.7 |
| update | 6 | 1.50 | 7.4 |

### Text shaping and frame cost (evidence 2)

`FrameBench` was extended with heavy cases and runs the real `SkiaText`. A CPU raster paint at 2400x1600 costs about 6 to 7 ms of each figure below.

| Case | Before | After |
|---|---|---|
| Open a 300,000-character line, no wrap | did not finish in 30 min | 10.7 ms |
| Open the same line, wrapped | over 60 s | 18.8 ms |
| Type in that line | not measurable | 7.3 ms (1.5 ms without paint) |
| Open a 30,000-line Java file | 85 ms cold | 14.8 ms |
| Type in that file | 10.0 ms | 8.8 ms (2.2 ms without paint) |
| 300-item transcript with 20,000-line tool outputs: first frame | 5,084 ms | 204 ms cold, 40 ms warm |
| Same transcript, streaming | at least 5 s a frame | 16.7 ms |
| Show 2,000 references | 236 ms (8,004 paragraphs shaped) | 124 ms (4,004) |
| Open a review of 80 files | 344 ms | 124 ms |
| Expanded 5,000-file folder, frame | 62.8 ms (p95 110.8) | 18.9 ms (p95 22.1) |

These are the causes found:

- **The likeliest cause of the 8 s hang.** An editor row was laid out 1,000,000 px wide with one line. The ellipsis then shaped every prefix of it, one grapheme at a time. It now halves its way to the cut. The hang report has no Java frames, so this link is likely but not proven.
- **Wrapping recounted columns.** It counted columns from the line's start at every cut; it now carries the column along.
- **Long rows are cells.** A row over 1,000 characters is laid out in cells of the font's advance and drawn only where it shows. Lines over 20,000 characters are not lexed, which is VS Code's limit.
- **The transcript recomputed every frame.** Every edit card ran a Myers diff on every frame. Every finished turn searched each command's output on every frame. `Diffs` and `AgentFiles.named` now remember both.
- **The paragraph cache thrashed.** A list longer than SkiaText's 512 kept paragraphs was shaped twice per frame. A text measured at least as wide as its lines now reuses its unbounded size.
- **Steady frames shape nothing.** Rest frames shape 0 paragraphs, glyph runs or shaper calls.

### Blocking on the UI thread

- **`ScopeAgents` held its lock while connecting MCP servers.** That took up to 40 s per server. The UI thread read `settings()`, `model()`, `ready()` and `canUseCodex()` under the same monitor, so a menu or Settings froze. They are now lock-free reads.
- **Launch waited for the login shell's `PATH`.** It took 1.3 s here, and up to 20 s when a shell rc file hangs. Launch now waits at most 3 s, then uses the `PATH` the last launch kept.
- **git status walked ignored folders.** `git status --ignored` walked `node_modules` on every refresh: 180 ms against 40 ms with `--ignored=matching`. The read went from 226 to 261 ms down to 78 to 103 ms on a 58,000-file project.
- **The folder panel had no limit.** It now shows 1,000 entries of a folder and says how many more there are.
- **The watcher stays small.** It registers the root, the expanded folders, the open files' folders and git's folders: 4 for the test project, whatever its size.
- **Everything else stays off the UI thread.** The audit grepped `env.*`, `Files`, `ProcessBuilder` and futures in update paths. All of them run inside `Cmd.perform` or `Cmd.stream`, apart from a few single `stat` calls.
- **Every message walked the search path of every open file.** On Windows the watchdog caught `update Code.Event` holding the UI thread for 250 ms, and right after a launch for 2.3 s, with the stack in `Programs.find` → `Files.isRegularFile`. `Code.sync` and `Decor.follow` ask `LspClients.language` about every open document on every message, and each answer walked the search path (18 folders, four `PATHEXT` names each): while jdtls imports a project those stats cost 1 to 35 ms, so one message waited 250 ms to 2.3 s. Where a program is, and where it is not, is now kept per name until `Restart Language Servers` (`LspClients.restart`), which is where reading `servers.json` anew already went, or until a command ends well (`Code.Recheck` asks `LanguagePort.rescan`), so a server installed from the Install button is found at once (`LspSearchLawsTest`); a miss is now believed only for ten seconds, so a server installed in any terminal while Lotuspad runs is found without a restart either (2026-12-09); a `servers.json` is still read again as soon as its time changes, so editing one applies at once. Where the nearest project `servers.json` is (a stat of `.lotuspad/servers.json` in every folder up to the home, per open file per message) is kept per folder too: walked again after two seconds, at once when the folder watcher reports a change at or above the folder (`Pad.Changed` → `LanguagePort.foldersChanged`), and after a rescan or a restart, so a warmed message costs three stats (the user's file, the project's, the trust record) whatever the depth (`LspSearchLawsTest`). The Windows log went from 44 UI-thread stalls (one of 3 s) in nine minutes to none after the startup paint.

### Language servers (evidence 3)

These numbers come from `RealProjectTest` on a copy of ezyfox with jdtls 1.63, two runs before the change and two after.

| | Before | After |
|---|---|---|
| Pointer questions in flight at once | 18 and 29 | 4 |
| Slowest pointer question | 5.7 and 7.8 s | 0.6 s |
| Pointer questions cancelled | 0 | 24 and 25 |
| "Unsupported notification" warnings | 12 and 14 | 0 |
| Find References of `EzyPacket` (151 places) | 8.5 and 10.9 s | 11.0 and 11.8 s |

These are the causes:

- **Pointer questions piled up.** Nothing was cancelled, so they waited behind each other.
- **A dead server stayed dead.** The question in flight waited 10 s for "TimeoutException: null", and every later one failed with "Stream closed" until a restart by hand.
- **Questions could go to the wrong server.** With two folders open, a question could reach the other folder's server.
- **jdtls's progress was ignored.** The status bar said "ready" while jdtls was still importing.

The policy is now data (`LspPolicy`):

- **Passive questions** wait 10 s and are quiet whatever happens. At most one of each kind is in flight per server, and the next one cancels the last.
- **Explicit questions** wait 60 s and show progress in the status bar. Escape cancels them. While the server loads, they answer "jdtls is still loading the project".
- **A server that dies** is told once and restarted after 1, 5 and 30 s, then left stopped.
- **At quit,** each server and its child processes are ended.

### Agent backends (evidence 4)

These are the causes, found by reading the code:

- `CodexServer` waited on `inbox.take()` with no limit, so a silent app server hung the turn forever.
- `call()` waited 60 s under a monitor that `initialize` also held, so Stop and approvals queued behind a start.
- Claude Code's reader also waited on `take()` with no limit.
- AgentScope retried every error, a 401 as well as a 429, and had no stall limit.
- `FolderSnapshot`'s git calls read their output before waiting, so their timeout never applied.

Now:

- **A dying process** ends the turn with its exit code and stderr. The next request resumes the thread.
- **A silent backend** shows "Waiting for Codex… 45 s" from 15 s and is given up after 10 min.
- **Stop** ends the turn at once.
- **AgentScope** retries 429, 5xx, overloaded and dropped connections up to 5 times, from 2 s to 30 s, said in the status line.

Every case runs against scripted fake processes. No real turn was started.

Tool outputs are kept to 64 KB, head and tail. For a session of 300 outputs, 100 of them 20,000 lines long:

| | Before | After |
|---|---|---|
| File size | 218 MB | 6.7 MB |
| Encode | 605 to 789 ms | 12 to 27 ms |
| Write | 178 to 233 ms | 7 to 13 ms |

### Long sessions (new)

`LongBench` (in `lotus-pad`'s tests, not run by `mvn verify`) times one frame's parts against the transcript's length. `SpinBench` counts the frames drawn while nothing is pressed. Medians on a CPU, before and after, at 2,000 items (42,976 laid-out boxes):

| Per call | Before | After |
|---|---|---|
| Clock tick | 8.79 ms, 12,971 KB | 1.01 ms, 509 KB |
| Pointer move | 22.89 ms, 25,983 KB | 1.64 ms, 1,060 KB |
| Overlay | 6.24 ms | 1.27 ms |
| Wheel | 29.97 ms | 12.47 ms |
| Refresh after a message | 59.38 ms, 51 MB | 40.72 ms, 21 MB |

What changed:

- **One walk per laid-out tree.** `Index` lists, in one walk, what the runtime looked for on every step: the nodes that take focus, the boxes to reveal, the styled, entering, leaving and cycling boxes, and the chord sink. `Measured` keeps it. A step that changes nothing now visits those boxes only.
- **Editors that did not change are passed over.** A refresh keeps an editor's state as it was when its text is the same rope, it asks for no new selection and it is not scrolled.
- **`Rope.contentEquals`** compares a text with a string by length and hash first, without building a string.

- **Caches sized to the session.** The caches of drawn replies, read Markdown, diffs, tool inputs and outputs held 512 to 1,024 entries. A conversation draws every item in order each frame, so past that size every lookup missed. They now hold 8,192 entries and 32 million characters. At 2,000 items the view went from 60.4 ms and 153 MB allocated a frame to 13.9 ms and 28 MB, and the heap after GC from 36 to 37 MB.
- **No disk reads per frame.** The view looked at every file a request mentions on every frame, and read every picture again once a conversation held more than 8. What a path holds (nothing, a file, a picture) is looked at once, and up to 256 pictures and 128 MB are kept.

- **A command's output in bounded memory.** `execute` read all of a command's output into memory, and a command moved to the background went on adding to it. `Captured` keeps its first 30,000 bytes and its last megabyte, and counts the rest. `OutputTail` keeps shared chunks, so an append copies its own bytes, not the whole 64 KB tail. Codex's last text of each edited file is kept for the 256 files used last.

- **Frames that reuse** ([ADR 0059](../adr/0059-incremental-frames.md)). Layout takes over the last layout's answers for the node instances both trees share, and the conversation's parts are memoized on what they read, so a streamed word lays out only what changed. At 2,000 items: view 13.9 → 6.2 ms, layout 57.9 → 2.3 ms, refresh 35 → 15.2 ms; heap after GC 39 MB.

- **A new tree costs less to step into.** Shifting a tree by its scroll offsets keeps every box that does not move (outside all scrolled boxes) as it is, without boxing an offset per box. Each node's path in the `Index` shares its parent's, instead of a copy per focusable node. The `Index` also lists the terminal grids told their size, which the refresh walked the whole tree to find. The refresh allocates 18 MB instead of 23 MB at 2,000 items.

- **Sessions saved by blocks** ([ADR 0060](../adr/0060-sessions-saved-by-blocks.md)). Each text of a session file is written once, and a file's later versions as their line edits; a later save adds a block of what changed. At 2,000 items with 100 files edited in 5 turns, the file went from 14,338 KB to 879 KB, encoding from 41.2 to 3.4 ms, reading it back from 66.0 to 4.2 ms, and a turn's save from 14 MB written to a 4 KB block.

- **A windowed transcript** ([ADR 0061](../adr/0061-windowed-transcript.md)). The conversation's column measures every item but places only those within a view's height of what is shown: 360 boxes at 2,000 and at 8,000 items. Scrolling past them lays the same tree out again without the view. At 2,000 items: refresh 13.3 → 0.40 ms, wheel step 8.2 → 0.08 ms, view 6.1 → 3.4 ms, layout 2.3 → 1.0 ms, heap 39 → 31 MB. At 8,000 items: refresh 128 → 0.39 ms, wheel step 55 → 0.09 ms, view 26 → 8.6 ms, layout 15 → 4.1 ms, heap 117 → 86 MB.

Still growing with the transcript: the view (memo lookups for every item, 8.6 ms at 8,000 items) and the layout (the measured size of every item, 4.1 ms). The runtime's steps no longer do.

The Files header's reveal action ([ADR 0043](../adr/0043-folder-panel-and-editor-panes.md)) reuses the runtime's scroll-to-row behavior. Two macOS Apple Silicon `LongBench frames` runs measured transcript refresh at 500 items at 0.22–0.23 ms and 228–231 KB per call before, and 0.27–0.28 ms and 228–229 KB after. At 2,000 items, refresh measured 0.16–0.18 ms and 215–217 KB before, and 0.22–0.23 ms and 215–217 KB after. These are ranges of run medians for time and means for allocation. Both revisions placed 356 boxes at 500 items and 360 at 2,000.

An editor's document ([ADR 0017](../adr/0017-keyboard.md), `Editor.document`) adds one `equals` per editor to `Interaction.refresh`, between the editor's id and the one its undo history keeps, and starts the editor afresh only when they differ. Two macOS Apple Silicon `LongBench frames` runs each, before (f482d74e) and after, medians and mean allocation per call: at 500 items, refresh 0.22–0.27 ms and 80 KB before, 0.21–0.23 ms and 80–81 KB after; at 2,000 items, refresh 0.12–0.15 ms and 76–79 KB before, 0.12–0.14 ms and 77 KB after; view and layout within the same noise (view at 2,000 items 0.91–1.13 ms before, 0.98–1.10 ms after). Both revisions placed 376 boxes at 500 items and 380 at 2,000. The cost stays flat with the transcript's length.

- **Inlays and paints** ([ADR 0062](../adr/0062-inlays-and-paints.md)) leave the transcript as it was: at 2,000 items, view 3.59 → 3.29 ms, layout 1.13 → 1.12 ms, refresh 0.46 → 0.48 ms, with the same allocation per call. In the editor (`FrameBench editor`, a 2 MB file of 45,296 lines), typing and scrolling are unchanged within the noise: typing 12.7 and 13.3 ms a frame before, 13.4 ms after (the other run's 18.4 ms was noise, as its paint shows). With a server's answers on every line (`FrameBench decorated`: 45,297 hints and 63,415 marks), a typed key costs 19.3 to 22.3 ms. The answers are carried through the edit (update, 1.5 ms) and the inlays and paints are made again (view, 5.2 to 6.0 ms). Scrolling stays at 9.3 ms. That cost grows with the answers in the file, not with the session.

- **Wrapping by drawn widths** (`DisplayMap.Widths`: a proportional font's rows, the composer's, fill the width they wrap at) leaves the transcript as it was. Four runs at 2,000 items, medians before and after: view 1.55 to 2.07 ms before, 1.81 to 2.03 ms after; layout 0.32 to 0.57 ms before, 0.47 to 0.56 ms after; refresh 0.13 to 0.24 ms both; allocation per call the same (view 1,995 to 2,004 KB, layout 239 to 243 KB). A monospaced font keeps `CELLS`, so the code editor measures one more cached text per `metrics` and nothing per character. A proportional font's widths are kept per measurer and font: ASCII in an array, other graphemes in a map of at most 4,096.

- **A key's hash, kept.** `Key` is a final class that works out its value's hash once, since the runtime hashes a key for every keyed node it walks, every frame, and a record value's hash was worked out again on each call. `NodeId.equals` was already bounded by the depth: it stops at the first ancestor both ids share as one instance, and a differing hash or step ends it at once. Two runs at 2,000 items, medians before and after, are the same within the noise: view 3.79 to 4.81 ms before, 4.40 to 4.44 ms after; layout 1.72 ms both times before, 1.31 to 1.78 ms after; refresh 0.52 to 0.55 ms before, 0.54 to 0.66 ms after; allocation per call the same. The keys in the transcript are mostly strings, whose hash Java already keeps; a record key gains more.

- **Run buttons read a big file once** ([ADR 0065](../adr/0065-run-buttons.md)). `FrameBench editor` (a 2 MB Java file of 45,296 lines) found the Lotuspad view at 170 to 190 ms a frame, while scrolling as well as typing. `Runnables` looked for mains and tests in the whole text on every frame: its memo keeps nothing heavier than a tenth of its weight, and 2 MB was heavier. The memo now holds 64 million characters, and a line is tried against a pattern only when it holds the word the pattern needs (`package`, `class`, `@`, `main`), and copied without its comments and strings only when it has a quote or a slash. Two runs, medians: scrolling 184 to 194 ms a frame before, 12.3 to 14.7 ms after (view 168 to 176 → 1.7 to 2.1 ms); typing 189 to 209 ms before, 37.5 ms after (view 169 to 188 → 17 ms). A typed key still reads the whole text again for its run buttons, so typing in a big file costs in proportion to the file, not to the session.
- **The editor's frame makes less.** Indent guides worked out a caret position, laying out a line of spaces, for every guide on every row; they now work it out once per depth in a frame. Highlighting copied its line states and lexed every shown line on every frame; a text and window that did not change now reuse the tokens and the states as they were (law: `HighlightLawsTest`, a window shown again lexes nothing), and a changed text copies the states once. Borders, shadows and icons are drawn with paints kept per thread and blurs kept by strength (`Pens`, at most 32; law: `PensLawsTest`, a reused paint draws what a new one draws), not a new native paint and filter per box. In the same runs the editor's part of the step went from 2.8 to 3.2 ms to 2.7 to 2.9 ms while typing, and from 2.2 to 2.3 ms to 2.0 to 2.1 ms while scrolling; the paint stayed at 12 to 14 ms.
- **Scrolling is a translation** ([ADR 0072](../adr/0072-compositor.md), step 1). A wheel step copied every box inside the scrolling box with its new place and built the frame's `Index` again for the copy. The frame now keeps the laid-out tree and the offsets (`Offsets`): hit-testing moves the point into a scrolling box's content, the painter translates the canvas, and what is on screen is asked of `Measured.screen`. `Scrolling.copy` is kept as the oracle (`TranslationLawsTest`, `TranslatedPaintLawsTest`). `FrameBench`, two runs, medians: the folder panel of 4,000 files scrolls in 15.3 to 16.8 ms a frame (was 27.6), its input 13.1 → 4.1 ms; the review of 80 files in 23.6 to 24.7 ms (was 38.8), its input 16.0 → 4.0 to 4.3 ms. The agent's transcript, already windowed, is unchanged (7.1 to 8.5 ms). What is left of the input and interaction time (about 4 ms each) is the hover and cursor work over a large tree.
- **The folder panel builds and lays out only what changed and what shows** ([ADR 0072](../adr/0072-compositor.md)). Each row is kept on what it reads (its entry, open, picked, revealed, its git tint and the panel's look), so an unchanged row is the same node from frame to frame. The rows are a windowed column, and a windowed column lays out the run on to a row that asks to be revealed, so Reveal Active File still scrolls to a row far away. `FrameBench folder`, 4,000 files, two runs: showing the panel again costs 34 to 38 ms a frame (was 104), view 35 → 10 to 11 ms, layout 36 → 15 to 16 ms, interaction 15 to 17 → 0.8 ms; scrolling costs 5.8 to 7.0 ms (was 15 to 17 after the translation, 27.6 before it). Showing the panel still measures every row once, as the last layout had none of them.
- **The review keeps each file and lays out what shows** (2026-12-07, [ADR 0077](../adr/0077-review-bands-and-unfolding.md)). A review of a session's 127 changed files (`LongBench review`, 40 lines each) cost 160 ms a frame after any message, a hover or a typed letter in the commit message: the view built every file's rows again (55 ms), and layout measured and placed 54,102 boxes (90 ms, refresh 17 ms). Each file is now kept on what it reads (`Review.FileKey`: its change, the lines left to show, split, focus, the comment written in it, its unfolded runs, the look and the code size), so an unchanged file is the same node, and the files are a windowed column. Two runs, medians: view 1.6 ms, layout 0.25 ms, refresh 0.45 ms, 1,590 boxes; the wheel 0.17 ms. Opening it still costs about 400 ms once (view 200 ms, layout 216 ms: every file's rows are built and measured the first time); opening it again finds the files kept.
- **The agent's questions as a card** ([ADR 0086](../adr/0086-agent-questions.md)) leave the transcript as it was. `LongBench frames` on macOS Apple Silicon, medians/p95 and allocation per call, base then branch. At 100 items: view 1.20/1.67 → 1.34/1.90 ms, 597 → 598 KB; layout 0.38/0.56 → 0.38/0.54 ms; refresh 0.24/0.42 → 0.25/0.38 ms. At 2,000 items: view 1.39/1.85 → 1.44/2.01 ms, 745 → 752 KB; layout 0.58/0.75 → 0.57/0.95 ms; refresh 0.19/0.27 → 0.17/0.36 ms. Review measured view 1.13/1.65 → 1.27/1.58 ms and 749 → 761 KB at 2,000 items. The cost stays flat from 100 to 2,000 items. The card is drawn only while a question waits.
- **Each view's own right-hand panel width** (2026-12-07, [ADR 0046](../adr/0046-workspace-restore.md)) reads one width a frame, chosen by the shown view, as before. `LongBench frames` on macOS Apple Silicon, two runs each, medians/p95 and allocation per call, base (69619d33) then branch. At 100 items: view 1.13–1.16/1.50–1.69 → 1.15–1.27/1.62–2.20 ms, 576–579 → 586 KB; layout 0.36–0.37 → 0.37–0.44 ms; refresh 0.21 → 0.22–0.26 ms. At 2,000 items: view 0.95–0.97 → 1.01–1.05 ms, 705–709 → 706–715 KB; layout 0.44–0.47 → 0.48–0.50 ms; refresh 0.12 → 0.13 ms. Within run-to-run noise; both placed 320 boxes at 100 items and 380 at 2,000, so the cost stays flat with the transcript's length.
- **Session tab groups** ([ADR 0087](../adr/0087-session-tab-groups.md)) add one pass over the shown session tabs per frame (`TabGroups.segments`, hash lookups, none when no session started another). `LongBench frames` on macOS Apple Silicon, base (69619d33) then branch, two runs each back to back, medians/p95 and allocation per call. At 100 items: view 1.27/2.20 and 1.27/1.87 → 1.28/1.95 and 1.25/1.66 ms, 577–586 → 579–586 KB; layout 0.41–0.42 → 0.40–0.41 ms; refresh 0.25 → 0.24 ms. At 2,000 items: view 1.00/1.31 and 0.94/1.36 → 0.94/1.40 and 0.98/1.30 ms, 677–694 → 691–700 KB; layout 0.48–0.51 → 0.46–0.51 ms; refresh 0.13 → 0.12–0.14 ms. Within noise; the cost stays flat from 100 to 2,000 items.
- **A pan holds its box by id** (22602dfa, [ADR 0016](../adr/0016-scrolling.md)): a move during a pan looks its scrolling box up in the frame's map of scrolling boxes by `NodeId` (one hash lookup) instead of walking every scrolling box for the one whose content is the same instance, so a pan's move costs less, and the same however many boxes scroll. `LongBench frames` has no pan; its pointer lines go through the same step. macOS Apple Silicon, base (a27fe0f6, v0.1.4) then this branch, run back to back twice each, medians/p95 and allocation per call. At 100 items: mouse move 0.15/0.23 and 0.15/0.38 → 0.14/0.32 and 0.15/0.26 ms, 52 KB both; wheel 0.11/0.18–0.21 → 0.11/0.20–0.37 ms, 42 KB; tick 0.03 ms, 5 KB; refresh 0.21–0.23 → 0.24 ms, 75 → 74–75 KB. At 2,000 items: mouse move 0.05–0.06/0.08 → 0.05–0.06/0.09–0.12 ms, 34–35 → 34–36 KB; wheel 0.05/0.07–0.08 → 0.05/0.09–0.12 ms, 35–37 KB; tick 0.01 ms, 5–6 KB; refresh 0.13–0.14 → 0.13 ms, 76–77 KB; view 1.02–1.05 → 1.00 ms; layout 0.49–0.50 → 0.45–0.48 ms. Within noise; both placed 320 boxes at 100 items and 380 at 2,000, so the cost stays flat with the transcript's length. The branch also passes every message through `Harness.checked` ([ADR 0087](../adr/0087-session-tab-groups.md): two identity compares, a folder check only when the shown session changes); `update` measured 0.07–0.08/0.12–0.14 ms before and 0.07/0.12–0.15 ms after, 7 KB at 100 items and 37 KB at 2,000 on both.
- **Long words in replies break into fragments** ([ADR 0029](../adr/0029-agent-chat.md), 2026-12-08): `MarkdownView.cut` makes a word longer than ten characters a few children of its wrapping row instead of one, once per drawn block (the reply memo keeps them); copying asks each selectable text for the wrapping row it flows in, during a selection only. `LongBench frames` on macOS Apple Silicon, base (dev 1e811707's `MarkdownView`) then branch, medians/p95 and allocation per call, on a busy machine. At 100 items: view 1.51/2.10 and 1.43/2.42 → 1.17/2.03, 1.18/1.85 and 1.83/5.20 ms, 586 → 580–586 KB; layout 0.47–0.50 → 0.37–0.57 ms, 149–151 KB both; refresh 0.29 → 0.21–0.37 ms. At 2,000 items: view 1.23/2.04 and 1.08/1.85 → 0.92/1.25, 1.64/4.54 and 1.41/2.36 ms, 677–700 → 674–696 KB; layout 0.49–0.64 → 0.42–0.75 ms, 302 → 300–303 KB; refresh 0.14–0.21 → 0.11–0.25 ms. The spread between runs is wider than any difference; the boxes placed grow from 320 to 328 at 100 items and from 380 to 392 at 2,000 (the bench's long words in fragments), and stay flat with the transcript's length.
- **Clickable breadcrumbs** ([ADR 0094](../adr/0094-clickable-breadcrumbs.md), 2026-12-08): the bar above an editor is one box per folder and one per symbol instead of one text for the path; the symbols are the outline already held, so a caret move recomputes `Outline.path` and asks nothing; a folder is read only when pressed, in a command. `LongBench frames` (the agent view, which the bar is not in, run to check nothing shared moved) on macOS Apple Silicon, base (21edb086) then branch, twice each back to back, medians/p95 and allocation per call, on a busy machine. At 100 items: view 1.82/4.37 and 1.90/3.98 → 1.36/2.08 and 1.86/5.35 ms, 599–601 → 595–598 KB; layout 0.53–0.54 → 0.41–0.51 ms, 130–131 KB both. At 2,000 items: view 1.55/3.86 and 1.63/3.94 → 1.44/2.81 and 2.01/4.18 ms, 742–757 → 742–747 KB; layout 0.61–0.77 → 0.69–0.78 ms, 238–241 → 241 KB. Within noise; 328 boxes at 100 items and 392 at 2,000 on both, flat with the transcript's length.
- **Answered UI blocks** ([ADR 0097](../adr/0097-answered-ui-blocks.md), 2026-12-08): each frame asks `Answers.of(session)`, which gives back the kept answer for the same list of items and otherwise folds only the items added since the last call and the last item; each part's key gets that part's locks, a binary search over the session's UI blocks (none in the bench). `LongBench frames` on macOS Apple Silicon, base (dev 73da05af) then branch, medians/p95 and allocation per call. Run with base first, the branch read slower in view, layout and refresh alike (refresh 0.10 → 0.20 ms, which the change does not touch), so the machine was the cause. Run with the branch first, twice each: at 100 items, view 1.05/1.39 and 1.10/1.44 ms (branch) against 1.09/1.58 and 1.03/1.41 ms (base), 593–595 KB on both; layout 0.32–0.34 ms on both; refresh 0.17–0.18 ms on both. At 2,000 items, view 0.92/1.34 and 0.92/1.26 ms against 0.93/1.16 and 0.92/1.21 ms, 722–735 KB on both; layout 0.40–0.41 ms; refresh 0.10 ms. 331 boxes at 100 items and 395 at 2,000 on both. The cost stays flat with the transcript's length.
- **Answered UI blocks, kept fold anchored on settled items** ([ADR 0097](../adr/0097-answered-ui-blocks.md), 2026-12-08): the kept fold was the fold of all items but the last, trusted only while the item before the last was unchanged, so every word of a sub-agent that is not last, every parallel tool result and every word streamed while a steer waits folded the whole transcript again, and a reply's blocks were copied into a new list each time. Now folds share append-only logs and a session keeps a fold at each settled user message, steer and reply. `LongBench answers` (new: one `Answers.of` call per frame, one reply in ten holding a UI block, one request in ten an action) on macOS Apple Silicon, base (fix/rustup-answers 1e6a882c) then branch, two runs each, median/p95 and allocation per call. While an item before the last changes: 79–95/113–141 µs and 180 KB at 1,000 items, 584–602/815–896 µs and 2.9 MB at 10,000, 14.3–14.7/16.2–17.3 ms and 139 MB at 100,000 before; 0.2/0.3 µs, 0.1/0.2–0.9 µs and 0.2–0.5/0.5–3.0 µs, 32–64 bytes, after. While a reply streams before a waiting steer: 54–56 µs, 577–603 µs and 14.2–15.1 ms before; 0.8–0.9 µs, 1.0–1.1 µs and 1.4–3.0 µs after. While the last reply streams: 0.8 µs, 1.2 µs and 1.4–2.4 µs before; 0.9–1.0 µs, 1.1 µs and 1.5–1.6 µs after. `LongBench frames` (base, then branch, one run each): at 500 items view 2.01/4.00 and 1.79/3.36 ms, layout 0.73 and 0.67 ms; at 2,000 view 1.75/3.94 and 1.43/2.02 ms, 751 and 779 KB, layout 0.77 and 0.61 ms, refresh 0.24 and 0.18 ms; 391 and 395 boxes on both. The cost of a frame stays flat with the transcript's length.
- **Double and triple clicks select by paragraph** ([ADR 0029](../adr/0029-agent-chat.md), 2026-12-08): the second press of a double click reads the texts of the wrapping row around the pointer as one text (`TextSelections.paragraph`, that row only, never the placed tree), and the third selects them all. `LongBench clicks` (new: the press that selects, on a word of a paragraph drawn word by word and on a paragraph drawn as one text) on macOS Apple Silicon, base (32787809) then this change, five runs each back to back in turn, 200 presses a line, median of the runs' medians with their range, allocation per press. At 500 items (396 boxes placed): double click on a word 87 (85–90) → 101 (94–111) µs, 33 → 37 KB; triple click on a word 56 (53–58) → 60 (55–62) µs; double click in one text 233 (227–243) → 229 (225–243) µs; triple click in one text 197 (193–202) → 198 (194–201) µs. At 2,000 items (400 boxes): 45.5 (44–46) → 50.4 (48–52) µs, 30 → 35 KB; 40.5 → 41.5 µs; 201 → 196 µs; 190 → 191 µs. The double click on a word pays 5 to 13 µs once a gesture for the row it reads; the other three lines are within their ranges, and no line costs more at 2,000 items than at 500. A press on one text is bound by measuring that text once (`pressAt`), which the selection reuses. `LongBench frames`, three runs each in turn, has no multiple click: every line's ranges overlap and the allocation per call is the same (at 2,000 items mouse move 0.05 ms and 34 KB, wheel 0.04–0.05 ms and 35 KB, tick 0.01 ms and 5 KB, refresh 0.09–0.14 → 0.12–0.21 ms and 78 KB, with the view line, which runs none of the changed code, spreading 0.80–1.03 → 0.94–1.32 ms between the same runs).

### Memory

`SoakTest` measures the heap after `System.gc()`:

- **500 files** opened, edited and closed: 17.2 → 19.5 MB.
- **Two sessions of 1,000 items,** streamed then deleted: 18.3, then 24.8 MB.
- **100,000 terminal lines:** flat.

The long mode, `-Dlotus.soak.long=true`, plateaus at about 26 MB.

These caches were bounded in characters as well as entries:

- the runtime's editor states, 32M characters (a closed tab kept its whole text until 64 others replaced it);
- the highlighting memo, 16M;
- SkiaText's paragraphs and glyph runs, 4M;
- the view memos, 8M each.

### The menu crash (evidence 6)

The abort is `NSInternalInconsistencyException`, "setting the main menu on a non-main thread". It was reproduced with the same frames by running `MacApp.keepMenus` in a JVM started without `-XstartOnFirstThread`. `MacApp` now changes AppKit only on the main thread and not while a menu is tracked; otherwise it logs one line and skips. The packaged app already passes the flag.

### Resizing the window (new)

Dragging the window's edge with a long agent session open was slow: in the render log (ADR 0070) the frames themselves took 3 to 16 ms, but 60 to 70 ms passed between one size and the next. A JFR recording of 241 scripted resizes (System Events setting the window's size, a copy of the user's `~/.lotuspad`) showed where the UI thread went:

- each size runs the view and lays the tree out again (`Loop.resize`), and the right panel's Commands section built every command's row again: 156 of 671 main-thread samples;
- `Interaction.sync`, which brings scroll offsets and colour tracks up to date, ran over every styled box on each of the three machine steps a resize takes (the tick before the refresh, the refresh, the frame's tick): 189 samples.

What changed: the Commands section is memoized on the session's items, compared by identity (`HarnessView.COMMANDS`), and `sync` keeps what it last worked out, so a step on the same laid-out tree whose offsets, tracks, hover, press and motion setting are the ones it gave returns them as they are (`Interaction.Synced`; `MotionTest.rememberingTheLastPassOfMotionChangesNothing` checks every state is equal with and without it). Main-thread samples over the 241 resizes, two runs each:

| | Before | After |
|---|---|---|
| Main-thread samples (10 ms) | 581, 565 | 313, 314 |
| UI-thread time per resize | about 24 ms | about 13 ms |
| `Interaction.sync` | 189 | 54 |
| The right panel's view | 173 | 19 |

The scripted resizes are paced by System Events (about 30 ms each), so the time between sizes in that run does not show the change; the samples do. What is left per resize is the layout's placing pass (a box that only moves is placed again, since a reused box must keep its rectangle), the view of the rest of the window and the overlay.

### Wrapped editors (new)

`FrameBench` (`wrapped`, `bigwrapped`, `editor`, `decorated`; `-Dbench.record=true` records a picture as the macOS host does instead of painting on a raster surface) on an Apple M3 Pro, median / p95 per frame:

| Case | Before | After |
|---|---|---|
| Scroll a wrapped 300,000-character line | 125.5 / 129.5 ms | 2.7 / 4.6 ms |
| Type in that line | 128.4 / 131.4 ms | 6.8 / 10.3 ms |
| Type in a wrapped 30,000-line Java file | 29.5 / 34.6 ms (input 22.1 ms) | 8.7 / 15.5 ms (input 0.5 ms) |
| Scroll a 45,000-line Java file, not wrapped | 3.5 / 5.9 ms | 2.9 / 5.4 ms |

`LongBench frames` at 500 and 2,000 items is unchanged (view 1.40 ms, wheel 0.05 ms at 2,000).

- **White space was read per row from the whole line.** Each shown row of a wrapped line asked `Decor.whitespace` for its line's blanks, so a 300,000-character line was read about 40 times a frame. A row now reads its own part and the runs of blanks that cross its ends.
- **A key rewrapped every line.** The display map of a wrapped file was made anew after each edit, reading every line through the rope. It is now made from the map of the text before the edit: lines the edit did not touch keep their rows, those after it move by the edit's length (`DisplayMap.of(old, …)`, law in `DisplayMapLawsTest`).
- **Still per key:** `Runnables` reads the whole file for run buttons after each edit (until ADR 0116: see "A key in a long file").

### The folder panel read as a project (new)

`TreeBench` (in `lotus-pad`'s tests) opens this repository in the Editor view with `lotus-pad`'s main and test packages open (368 rows) and times a frame that builds every row again, a frame that keeps them, and `PadView.rows` alone, on dev (before ADR 0091) and after it:

| Case | Before | After |
|---|---|---|
| Frame, every row built again | 6.9 ms | 7.1 ms |
| Frame, rows kept | 4.5 ms | 4.5 ms |
| `PadView.rows` | 3.34 ms | 3.38 ms |

The first cut cost twice as much (`PadView.rows` 6.9 ms): every package row asked the panel's filters (`Workbench.shown`, a sort and the exclusion globs) for its whole listing to see whether it holds one folder. `Tree.chain` now stops at a listing with more than one entry not hidden by a dot before it asks them. `LongBench frames` at 2,000 items is unchanged (view 0.88 / 1.25 ms before, 0.95 / 1.15 ms after; wheel 0.04 ms).

- **Kept per folder (2026-12-08):** `Workbench.shown` keeps each open folder's shown entries in a `Memo` (2,048 folders, 400,000 entries) keyed on the listing, the roots and the compiled exclusions by identity and the settings by value, so a frame filters and sorts no listing that did not change (`WorkbenchLawsTest`: what is kept follows every setting change). `TreeBench`, two runs each: `PadView.rows` 3,420 and 3,455 µs before, 54 and 54 µs after; a frame with every row built again 7.0 to 7.4 ms before, 3.5 to 3.9 ms after; a frame with the rows kept 4.5 to 4.7 ms before, 1.1 ms after.
- **External Libraries (2026-12-08):** [ADR 0098](../adr/0098-external-libraries.md) adds a folded External Libraries row under each project, read in a command and kept by modification time, so a frame reads no manifest. `TreeBench` on this repository (374 rows, no shelf open), two runs each on `dev` (6b0bb626) and on the change: `PadView.rows` 56 and 58 µs before, 57 and 59 µs after; a frame with every row built again 4.1 to 4.7 ms before, 3.5 to 4.1 ms after; a frame with the rows kept 1.1 to 1.3 ms before, 0.9 to 1.4 ms after. With the shelf open on a Node project (dependencies, `@types`, devDependencies and `lodash`'s folder listed, 658 rows): `PadView.rows` 9 to 11 µs once warm, a frame with every row built again 5.5 to 5.8 ms, one with the rows kept 1.4 to 2.1 ms.
- **A group of libraries is capped (2026-12-08):** an External Libraries group, like a folder, shows at most `PadView.FOLDER_ROWS` (1,000) libraries, then a row that says how many more. `TreeBench --crates 3000` (a Rust project whose `Cargo.lock` pins 3,000 crates, its `Cargo.lock` group open), three rounds each: before, 3,005 rows, a frame with every row built again 31 to 38 ms, one with the rows kept 6.2 to 7.6 ms, `PadView.rows` 112 to 136 µs; after, 1,006 rows, 9.8 to 10.9 ms once warm (15 to 20 ms the first round), 1.9 to 3.0 ms, 88 to 108 µs. At 20,000 crates the frames stay the same (9.7 to 10.3 ms, 2.6 to 2.7 ms once warm); `PadView.rows` still walks every library, 225 to 269 µs.

### A reply streaming beside the editor (new)

[ADR 0092](../adr/0092-streaming-beside-the-editor.md). `FrameBench beside` (new: the Editor view with a 3,000-line Java file open and the conversation in the right panel, 80 pieces a second, 240 frames) and `FrameBench agent` (the conversation alone), `-Dbench.record=true`, 2,000 items, on an Apple M3 Pro. Two runs each on `dev` (b8b6ab53) and on the change; medians per streamed frame, and the bytes a frame allocates (new in `FrameBench`):

| Case | Before | After |
|---|---|---|
| Beside the editor: frame | 3.49, 3.64 ms | 2.03, 1.39 ms |
| Beside the editor: view | 1.28, 1.34 ms | 0.92, 0.64 ms |
| Beside the editor: layout | 0.51, 0.53 ms | 0.47, 0.38 ms |
| Beside the editor: interaction and overlay | 1.26, 1.25 ms | 0.22, 0.13 ms |
| Beside the editor: allocated a frame | 3.42, 3.41 MB | 1.62, 1.63 MB |
| Beside the editor: text measures a layout | 73 | 63 |
| The conversation alone: frame | 1.78, 2.70 ms | 2.19, 1.47 ms |
| The conversation alone: allocated a frame | 1.48, 1.45 MB | 1.45, 1.47 MB |

At 100 items beside the editor: 3.65, 3.96 ms and 3.2 MB before, 1.69, 1.33 ms and 1.4 MB after. `LongBench frames` at 2,000 items: view 1.31, 1.32 → 0.83, 0.93 ms, layout 0.57, 0.56 → 0.40, 0.41 ms, refresh 0.21 → 0.10 ms, overlay 0.04 → 0.03 ms and 34 → 27 KB; tick, pointer move and wheel unchanged. `LongBench apply` is unchanged: a piece costs 2.8 µs at 1,000 items and 8.8 µs at 5,000.

A JFR profile of `FrameBench beside` before the change, by first `lotus.` frame: the largest allocations were `Editors.minimap` (about 230 MB over the run), `Keystroke.<init>` (the key bindings resolved every frame) and `Style.with`; the hottest CPU leaf was `RopeTree.lineStart` (a tenth of the samples). None of it was about the transcript.

- **The editor's pane was built again every frame.** A streamed piece changes only the harness, yet the view built the editor and its bars anew, so layout measured them again. `PadView.text` now draws them from the model with a fixed harness and keeps the last one (laws in `TextAreaMemoLawsTest`).
- **The editor's lines were worked out again every frame.** `Interaction.overlay` asked `Editors.view` for the editor's rows, highlights and minimap on every frame. Its `Area` was a new instance each frame only because `usedAt` moved. The view is now kept per editor while its inputs draw the same (law in `EditorViewMemoLawsTest`).
- **Every piece was a step.** Pieces of one reply that come within one frame are now one step (`Program.joins`, `Harness.join`; laws in `JoinLawsTest` and `StreamJoinLawsTest`). At the bench's 80 pieces a second this saves little, since a frame holds one or two. It bounds the work of a faster stream to one step a frame.
- **Still per frame:** the title bar, the sidebar, the activity bar and the status bar are still built every frame, and the painter still records the whole window.

### A step that copies nothing of the transcript (new)

A session's items are a `Seq` (lotus-agent: an immutable 32-wide trie with its last node apart, `SeqLawsTest`), so a streamed piece puts one item back in O(log n) instead of copying the list; a text or thought piece looks only at the last item; and the changed files are copied only by a step that changes one (`Session.Frozen`). `LongBench apply`, two runs each, a reply of 1,000 characters: before 2.3 and 2.3 µs and 8,293 bytes a piece at 100 items, 2.8 and 2.6 µs and 22,677 bytes at 1,000, 6.4 and 6.4 µs and 86,677 bytes at 5,000; after 1.0 and 4.6 µs (warm-up) and 6,453 bytes at 100, 0.4 and 0.4 µs and 6,469 bytes at 1,000, 0.2 and 0.2 µs and 6,469 bytes at 5,000. With files changed at 1,000 items: 50 files 9.5 and 8.3 µs and 29,712 bytes before, 0.7 and 2.0 µs and 472 bytes after; 300 files 9.1 and 8.9 µs and 62,288 bytes before, 0.4 and 0.4 µs and 448 bytes after. `LongBench frames` at 2,000 items after: view 1.07 and 0.90 ms, layout 0.40 and 0.41 ms, refresh 0.14 and 0.10 ms, the same as before within noise.

- **Still per piece:** the streaming reply's text is joined anew (`r.text() + delta`), so a piece grows with that one reply's length (about one byte a character: 25 KB at 20,000 characters), never with the session's.

### The wheel over a panel (new)

[ADR 0016](../adr/0016-scrolling.md). The report: the editor scrolls smoothly, the folder panel and the right panel do not. `LongBench panels` (new: 2,000 files open in the folder panel, a 3,000-line file in the editor, 500 items in the conversation beside it, the pointer resting on each in turn; a trackpad turns 6 px a frame, a mouse wheel a 40 px notch every sixth frame; `-Dbench.record=true`), Apple M3 Pro, two runs each on `dev` (2c735607) and on the change:

| Case | Before | After |
|---|---|---|
| Folder panel, trackpad: event / frame | 0.13, 0.08 / 0.62, 0.52 ms | 0.09, 0.09 / 0.54, 0.57 ms |
| Folder panel, notch: largest move in a frame | 40 px, 40 of 240 frames moved | 10.9 px, 239 of 240 |
| Folder panel, notch: frame | 0.41, 0.42 ms, 311, 283 KB | 0.40, 0.40 ms, 293, 297 KB |
| Conversation beside, notch: largest move in a frame | 40 px, 38 of 240 frames moved | 10.9 px, 238 of 240 |
| Editor, trackpad: frame | 6.57, 6.82 ms, 3.8 MB | 6.18, 6.60 ms, 3.8 MB |
| Editor, notch: largest move in a frame | 10.9 px, 239 of 240 | the same |

- **Cost was not the cause.** A trackpad moved every place 6 px a frame, 1:1, at once; a panel's frame cost a tenth of the editor's (no message, no view, no layout; the editor's wheel sends `CaretAt` and builds the view each frame).
- **Notches were.** Only the editor's branch of `Interaction.wheel` read `Wheel.stepped` and glided; a scrolling box jumped a whole notch in one frame. It now glides on the same spring.
- `LongBench frames` at 500 and 2,000 items is unchanged: wheel 0.10, 0.10 → 0.11, 0.11 ms and 0.04, 0.05 → 0.05, 0.05 ms, 35 to 42 KB.

### The minimap on every frame (2026-12-09)

- A JFR recording of a running window (827 s, an editor with its minimap open) put 10.7% of the main thread's samples in `RopeTree.lineStart`, all reached from `Editors.minimap`, and 29.3 GB of `Object[]` in `Interaction$Overlay.<init>` (35 MB/s on the UI thread, copying five identity maps a frame). ZGC was not the cause: 1,271 pauses took 9.4 ms together.
- Frames while scrolling: 37 over 100 ms, 218 ms the longest.
- After ADR 0107: a miniature row is worked out once per map, highlighter, strip width and marks (bounded to 4,096 rows), and the overlay holds the maps it is given.
- `LongBench blame -Dbench.lines=5000`: a frame 0.11/0.32 ms and 69 KB → 0.10/0.20 ms and 63 KB.
- `LongBench minimap -Dbench.minimap.lines=5000` (2,814 blocks in the miniature): a frame that changes nothing 45 → 38 KB; one step of a scroll 2.15/3.83 ms → 1.97/3.16 ms (median/p95), allocation unchanged. The step is the text area's own rows.
- Not yet re-recorded with JFR on the installed app.


### Positions on a frame's path (2026-12-09)

- After the minimap left the frame's path (ADR 0107), JFR put 46% of the remaining `RopeTree.charAt` samples behind `Lsp.lineEnd`: `pos` and `index` counted characters from the start of the text.
- `LongBench lsp -Dbench.lsp.lines=5000`, 1,000 conversions: `Lsp.pos` 731.9/765.1 ms → 0.46/0.59 ms, `Lsp.index` 727.1/752.0 ms → 0.43/0.53 ms (ADR 0108).
- Still open: `Style.with`/`Style.combine` in `Overlay.styleOf` (20% of the allocation, 3% of the main thread's samples) and the folder watcher's probing (`newDirectoryStream` 18% and `UnixFileAttributes.get` 13% of the allocation).

### A key in a long file (2026-12-11)

- `FrameBench big` at 10,000 and 50,000 lines (`-Dbench.lines`) found a key's `view` at 2.4 and 7.3 ms and its allocation at 5.4 and 16 MB. Typed at 90% of the file (`-Dbench.at=0.9`), a frame took 23 and 65 ms, with 103 MB allocated at 50,000 lines.
- JFR: `Runnables.find` read the whole file on every key (47% of the samples, about 60% of the sampled allocation); the minimap's colours were memoized under the miniature an edit replaces, so a key lexed from line 0 (98% of `Interaction.overlay` when typing at 90%); `Editors.longest` and `Brackets.partner` copied the text on every key.
- After ADR 0116 (each whole-file fact carried across an edit by `Lines.changed`): a key's frame is 12 to 16 ms at both sizes, top and at 90%, wrapped or not; `view` 0.9 to 1.8 ms and 2 MB a key at both sizes. `FrameBench editor` (45,296 lines): `view` 7.15, 6.72 → 1.16, 1.67 ms, 14.6 → 2.1 MB a key.
- Still proportional to the file, at memory-copy speed: `Highlights`' line states, a wrapped map's row arrays, a scan's marks. An edit that changes the scan's state for the rest of the file (an unclosed `{`, `/*`) rescans to the end once.

### A streamed word in Studio's long conversation (2026-12-11)

- `TranscriptBench` (Studio's tests) at 100, 1,000 and 4,000 items found a streamed word's `view` at 2.00, 10.2 and 38.4 ms and its layout at 1.89, 15.5 and 66.4 ms: the windowed column (ADR 0061) placed only the rows near the view, but the view drew every row again (its context holds the session's size) and layout measured every one.
- After ADR 0126 (lazy rows: layout draws and measures only the rows near the view): `view` 0.61, 0.50 and 0.59 ms, layout 1.17, 0.92 and 0.90 ms. The wheel through the conversation laid the tree out again 13 to 27 times in 240 steps (11 to 21 before), at most 3.5 ms each.
- Still proportional to the conversation, by reference: the view's list of parts, and `LazyRows` comparing a new list with the last by identity.

## Still unknown

- **The owner's actual hang or crash may be none of the above.** The Dec 3 builds left no Java exception, and no hang report exists after Dec 2. The next one will leave a trace in `~/Library/Logs/Lotuspad.log`:
  - `lotus: the UI thread has been busy for N ms in <phase> <subject>` with a stack. The subject is a message class such as `Code.Hovered`, or an event such as `EventFrameSkija`. Read the topmost `lotus.` frames.
  - `lotus: <phase> failed (<subject>): <exception>` with a stack, for a fault Lotuspad survived.
  - `lotus: slow command: <message> took N s`, for background work that is slow but harmless to the window.
  - A table of where the UI thread's time went, at each exit.
  - If the log ends without that table, the process died without running its shutdown hooks. That points to a native crash or a kill; look in `~/Library/Logs/DiagnosticReports` for a `Lotuspad*.ips` at that time.
  - Copy Diagnostics in the palette puts the table and the newest 100 lines on the clipboard.
- **The 34 GB of writes is not explained.** The report's path fits the owner's SDKMAN JDK, which jdtls, Maven, Lotuspad run from a terminal, and Zed's jdtls all run on. Zed's jdtls was seen running on this machine with `-data ~/Library/Caches/jdtls/...`. Lotuspad's jdtls data folders are stable per project (`~/.lotuspad/jdtls/<hash>`, 0.5 to 103 MB), and no loop that re-imports was found.
- **The minutes-long jdtls import did not reproduce.** A cold import of the ezyfox copy was ready at 4 to 5 s and done building at about 8 s.
- **Still over the 50 ms budget:**
  - the first frame of a heavy transcript, 204 ms cold, once per session opened;
  - showing 2,000 references, 124 ms, and typing with the list open, 27.6 ms (the list places every row: it could be a windowed column, ADR 0061);
  - opening a review of 80 files, 124 ms.
- **The transcript's view and layout still grow with its length,** by about 1 µs and 0.5 µs an item (ADR 0061).
- **Not done:**
  - the per-request `codex exec` fallback has no stall limit;
  - the full text of a capped tool output is not kept anywhere;
  - `Diff.myers` copies its frontier at every step, so very large diffs cost memory;
  - every watcher `Changed` reads every open file of the folder again;
  - `Code.sync` asks `LspClients.language()` for every open document on every message (1.5 ms at 60 tabs).
- **Not checked on a real GPU window.** The paint costs above were measured on a CPU raster.
