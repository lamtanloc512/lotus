# 138. Alt is a shortcut modifier off macOS

> Vietnamese reader copy: [0138-alt-is-a-shortcut-off-mac.vi.md](0138-alt-is-a-shortcut-off-mac.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** A focused text input or editor kept every printable key without Control or Command
  for typing, so on Linux and Windows Alt with a letter (Find's Alt+C, Alt+W, Alt+R, Rerun Last Task
  Alt+T, Alt+G B) never reached its binding while the caret was in an editor or a field, and the
  letter X11 reports after it could be typed. The rule fits macOS, where Option types characters
  (⌥C is ç); off macOS Alt types nothing, AltGr being a key of its own (X11's ISO_Level3_Shift, or
  Control and Alt together on Windows).

## Decision

**A keystroke is a shortcut by platform** (`Keystroke.isShortcut(Platform)`): Control or Command
held, or Alt off macOS. `Interaction` asks it wherever it tells typing from a shortcut: a focused
field and an editor keep only what is not a shortcut, a grid's typed text likewise, and the stray
text the system sends after a shortcut's key (X11's "c" after Alt+C) is dropped. macOS is
unchanged: Option with a letter is typing there.

## Consequences

- On Linux and Windows every Alt binding works with the caret in an editor or a field, and an
  unbound Alt with a letter types nothing, as there.
- AltGr still types: X11 does not report it as Alt, and Windows reports it with Control, a shortcut
  already before this decision as after.
- Laws: `AltShortcutTest` (off macOS Alt+C runs its binding and types nothing; on macOS Option+C
  types ç; Alt is a shortcut exactly off macOS).
