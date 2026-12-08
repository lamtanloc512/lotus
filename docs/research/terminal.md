# The terminal, optimised: numbers before and after, and what is left

> Vietnamese reader copy: [terminal.vi.md](terminal.vi.md).

Work of 2026-12-03 on Lotuspad's built-in terminal (`lotus.core.vt`, `Node.Grid`, the grid painter,
`lotus.process.PtyProcesses`, `lotus.pad.Terminals`). Every number below was measured on the same machine
(Apple M-series, 14 cores, macOS, Java 25.0.5.1). The benches live in the test sources and are run by hand:
`TermBench` (lotus-pad: a real pty, with a simulated UI thread drawing a frame every 16.7 ms), `GridBench`
(lotus-render: paint), `ScrollbackBench` and `VtBench` (lotus-core).

## What was wrong

1. **A crash in the painter's test, and a real font bug behind it.** `GridPaintTest` failed with
   `ArrayIndexOutOfBounds`. The test read a pixel outside its image, because the grid was 488 px wide in a
   380 px box: on macOS "DejaVu Sans Mono" is missing, Core Text has no `monospace` alias, and the grid fell
   back to Helvetica Neue (12.2 px a cell instead of 8.5). Any machine without the code font got a
   proportional terminal.
2. **Every read was a message, parsed on the UI thread.** macOS pty reads are about 1 KB, so `seq` made
   190,000 messages a second, each parsed by `update` on the UI thread. Under `yes` the queue grew without
   bound (308 MB waiting) and Ctrl-C took 12 seconds to show.
3. **A cell was a `String`.** A row was a `String[]` and a `long[]`, so a scrollback row cost 1 to 2.6 KB.
4. **The painter drew one character at a time**, each a paragraph: 7.6 ms for a 200x60 grid.
5. **A combining mark threw in the view.** `e` + U+0301 made a run count two cells for one, the next run
   overlapped it and `Cells` threw `IllegalArgumentException`: any Vietnamese typed decomposed.

## What changed

- `SkiaText` resolves `monospace` to an installed fixed-pitch face, and `Grids.spec` ends a grid's family
  stack with it, so layout, input and paint measure the same monospaced cell. `GridPaintLawsTest`: any
  `Cells` paint without an exception, inside the grid's box.
- `TermFeed` (lotus-core) parses on a parser thread of its own, behind a 256 KB buffer. When the buffer is
  full the reader waits, the pty's own buffer fills and the program waits: back-pressure instead of a
  queue. The UI gets the newest `Terminal` as an immutable frame at most every 8 ms, at once after a quiet
  spell (so an echo is not delayed), and never half drawn during a synchronized update (mode 2026, up to
  150 ms). `Consoles` (Lotuspad) keeps one feed per program by `ProcessId` and resizes feed and pty together.
- Rows are flat: an `int` code per cell (0 blank, -1 a wide character's tail, a code point, or a cluster
  index), a `long` look per cell, both trimmed when a row scrolls off, no look array when a row has none.
  `Screen.scrolledOff` counts every row that ever scrolled off, so a view scrolled back and a selection
  stay on their text while output goes on.
- The painter draws runs: `SkiaText.drawCells` builds one text blob per run and font, each glyph at its
  column (a wide one centred in two cells, a character the font lacks from the system's fallback), and keeps
  the blobs by text, spec and cell size. `TermCells` remembers the rows it drew by identity, so a row that
  only moved up costs nothing. `BoxGlyphs` draws box drawing (read from the Unicode names), blocks and the
  Powerline separators as shapes that fill their cell, with no gap between rows of any height.
- Reflow: resize wraps the primary screen and its scrollback again; the cursor keeps its character and the
  prompt stays at the bottom. It runs in the feed, off the UI thread (10,000 rows take 3 to 6 ms). At a
  shell's prompt (OSC 133 A, until C) the prompt's rows are blanked and keep their count instead: the shell
  redraws it by moving up the rows it drew, and a prompt wrapped again would leave copies of itself.

## Numbers

TermBench, 80x24, real pty (`/tmp/terminal-bench-before.txt`, `-after.txt`):

| Stream | Before: messages/s, UI ms per frame p95 (max) | After |
|---|---|---|
| `seq 1 2000000` | 189,000/s, 13.8 (30.5) | 166/s, 0.25 (16.2) |
| `yes \| head -n 3000000` | 147,000/s, 7.4 (31.9) | 157/s, 0.06 (23.4) |
| `cat` of 50 MB | 78,500/s, 164 (164); 80 MB/s | 134/s, 0.66 (4.3); 97 MB/s |
| 100k coloured lines | 141,000/s, 11.5 (11.5) | 136/s, 0.59 (0.59) |
| `find /` for 10 s | 17,400/s, 2.9 (19.2) | 176/s, 0.08 (0.33) |
| `yes`, then Ctrl-C | backlog 308 MB; stop 12,074 ms; echo 12,075 ms | backlog 1.1 MB; stop 34 ms; echo 16 ms |

`seq` and `yes | head` are bound by the programs (they write a line at a time to a tty), not by the
terminal. "UI ms per frame" is the terminal's share: applying the messages and drawing the screen as cells.

GridBench, 200x60 coloured text at scale 2, raster: 7.63 ms a frame before, 2.40 after (2.49 while
scrolling).

ScrollbackBench, bytes of heap per scrollback row (10,000 kept): 80 columns plain 1,142 before, 355 after;
coloured 1,033 and 791; 200 columns plain 2,577 and 352; coloured 2,480 and 798.

VtBench (parser and screen, 64 KB chunks): 104 to 116 MB/s plain, 79 to 111 MB/s coloured; the parser alone
570 to 614 MB/s. Unchanged in kind; the work moved off the UI thread.

## Correctness checked with real programs

`RealProgramsTest` (opt-in: `-Dlotus.realPrograms=true`) runs, on a real pty in a temporary HOME: a progress
line redrawn with `\r` and backspaces, less (alternate screen, paging, the prompt back), vim (insert
Vietnamese, `:wq`), git log --graph --color, top, man, tmux with two panes, and a shell whose long line
reflows wider and narrower. All pass on macOS.

Added to the screen: OSC 7 (the folder, so a new tab opens there), OSC 8 hyperlinks per cell (kept through
the scrollback and a reflow), OSC 52 clipboard writes (copied only when Settings allows), a bell count,
DECRQM answers, emoji ZWJ sequences, flags and VS16 in one wide cell, the padded blank a wrapped wide
character leaves. Focus reporting (mode 1004) through the grid's new `onFocus`.

## Using it

Input methods: the grid hears `onCompose`, so Vietnamese Telex forms at the cursor, underlined, and only
the commit is written. Option as Meta is a setting (off on macOS). ⌘C copies, ⌘V pastes (bracketed), ⌘K
clears the scrollback and keeps the prompt, ⌘-click opens an address in the browser or `path:line:col` in
the editor (relative to the terminal's folder). A tab that printed while hidden shows a dot; a scrolled-back
view has a quiet button back to the newest output; the panel's height is bounded by the window and its
edge follows the pointer 1:1. The colours come from the look's `terminal.*` keys, and text keeps 4.5:1
contrast with its cell as VS Code's `minimumContrastRatio` does. Programs die with the app.

## What is left

- ⌘F find in the scrollback.
- A scrollbar, and momentum scrolling beyond what the trackpad sends.
- A blinking cursor (DECSCUSR's blink is read, never drawn) and a cursor-blink setting.
- Underlining a link while ⌘ is held over it (the click works; there is no hover look).
- Asking before closing a tab whose shell runs a command (it hangs the process tree up instead).
- Tab titles from the foreground command when the shell sets none (OSC 0 and 2 are followed).
- The IME candidate window's place over a grid was not checked in a real window (no synthetic input was
  allowed); the composition itself is tested headless.
- XTVERSION, OSC 4, 10 and 11 colour queries, the title stack, DECLRMM, DCS passthrough.
- Scrollback rows still keep a `long` look per cell when coloured (about 800 bytes a row); runs of looks
  would halve it.
- ConPTY on Windows.
