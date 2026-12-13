# 135. The Keymap section searches, and every key is written for its platform

> Vietnamese reader copy: [0135-keymap-search-and-platform-keys.vi.md](0135-keymap-search-and-platform-keys.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** Settings › Keymap listed all 171 commands with no way to find one, and the page's
  search found settings only. On Linux and Windows the key column, sized for macOS's short glyphs
  (`⇧⌘P`), cut longer labels (`Ctrl+Alt+Shift+-`), the page spoke of the menu bar, and hints across
  the views were written with macOS's glyphs whatever the platform (`⌘O`, `⌘↩ to commit`, `Close
  (⌘W)`, `⌘Q again to quit`).

## Decision

**The Keymap section has its own search** (`domain.commands.KeySearch`, pure): a command is kept
when every word of the query is in its category, title, id or its keys, as this platform writes
them (`Ctrl+Shift+P`) or as a key map file does (`mod-shift-p`), ignoring case. The field keeps its
text as the page's draft `keymap.search` (`SettingsMessage.Typed`); beside it, how many commands
are kept of all. The page's own search lists the matching key bindings (at most 30) under the
matching settings.

**Keys are written for the platform.** The key column takes its label's width; the menu bar is
named on macOS only. Every hint and tooltip that names keys asks `ui.KeyLabels.of("mod-o")`, which
writes them as the key map does for the process's platform (`⌘O` on macOS, `Ctrl+O` elsewhere); a
handler uses the state's platform (`Keymap.Keys.parse(...).label(s.commands().platform())`); a
setting's text names both (`⌘-click (Ctrl-click on Linux and Windows)`).

## Consequences

- A view that names a key must not write a glyph by hand; `KeyLabels` is the one way.
- Laws: `KeySearchLawsTest` (an empty query keeps all, every word is in what is kept, a longer query
  keeps no more, a command is found by its Linux keys and by its key map form).
