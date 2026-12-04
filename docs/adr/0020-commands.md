# 20. Commands

> Vietnamese reader copy: [0020-commands.vi.md](0020-commands.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-02
- **Status:** Accepted
- **Context:** See [`command-registry.md`](../research/command-registry.md)

## Decision

a command is data (`Command`: id, title, category, and either a state-to-`Optional<Msg>` function or a keystroke the focused text field handles); keys are a separate `Keymap` of rules by context that the user's key map overlays (`defaults.then(user)`; task 2.5: `~/.lotuspad/keymap`, `[context]` sections of `keys = command` lines, `= -` to unbind, read purely by `UserKeys` (law: parse of render is the key map), kept in the model and applied again when the file is saved; Open Key Map in the palette and Settings, whose Editor page lists the problems the user's rules cause; the native menu bar takes them at the next launch); one `CommandRegistry` gives the `onKey` bindings, the menu bar and the palette, and `problems` checks references and conflicts on every platform. The palette (⇧⌘P, Ctrl+Shift+P; `Palette`, a layer over both views) lists the `Send` commands that give a message in the state, never itself, with the keys as the platform writes them, recent ones first when the field is empty (kept in the model); `Press` commands are left out until a program can press a key for the focused field (see the open questions); a sequence is written as Zed writes it (`⌘K ⌘S`). Its field and row window are `Picking`, shared with the symbol pickers. In `lotus.pad` until a second program needs it.
