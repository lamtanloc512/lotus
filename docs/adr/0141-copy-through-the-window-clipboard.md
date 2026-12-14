# 141. A program copies through the window's own clipboard

> Vietnamese reader copy: [0141-copy-through-the-window-clipboard.vi.md](0141-copy-through-the-window-clipboard.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-14
- **Status:** Accepted
- **Context:** The runtime put text on the clipboard only for the user's own Copy in a field, an
  editor or selected text (`Interaction.Copy`, set by the host with JWM's clipboard). A program that
  copied by itself — Lotus Studio's Copy Session ID, Copy Path, Copy and Trim, a terminal's selection
  and OSC 52, Copy Diagnostics — ran a program to do it (`pbcopy`, `clip`, `wl-copy`, else `xclip`),
  so on a Linux without wl-clipboard or xclip nothing was copied and an error was said.

## Decision

**`Cmd.copy(text)`**, a new leaf of `lotus.api.Cmd`: the loop hands its text to a copier the host
sets (`Loop.onCopy`) as the command starts, and it sends no message. The desktop host sets it with
JWM's clipboard on the UI thread, as the user's own Copy; the headless host keeps it as its
clipboard, which tests read.

**Lotus Studio copies through it.** `Copies.copy(text, then)` is the copy and then the message the
old request's answer made (`Copies.texts` reads what a command copies, for tests); `CopyText`, its
performer and `DesktopCommands.copy` are gone. Copy Diagnostics now only gathers its text off the UI
thread, and the handler copies it.

## Consequences

- Copying needs no program installed on any system, and works the same as the user's own Copy.
- Laws: `CopyCmdTest` (a copy reaches the clipboard and sends nothing); the handler tests read
  `Copies.texts`; `StudioAgentHeaderTest` copies the session's id.
