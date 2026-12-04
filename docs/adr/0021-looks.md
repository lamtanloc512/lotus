# 21. Looks

> Vietnamese reader copy: [0021-looks.vi.md](0021-looks.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-03
- **Status:** Accepted
- **Context:** See [`vscode-themes.md`](../research/vscode-themes.md)

## Decision

the default look is VS Code's own, Light Modern and Dark Modern, because the Auvyx zinc look was hard to read; Auvyx stays as Lotus Light and Lotus Dark. `lotus.kit.Look` is a `Theme` with its `SyntaxTheme`; `Look.bundled()` lists Light Modern, Dark Modern, Light+, Dark+, Lotus Light, Lotus Dark. VS Code's `extensions/theme-defaults/themes/*.json` ship unchanged (MIT, `lotus-kit/NOTICE`) and are read by the pure `VsTheme.parse` (JSON with comments, `include` chains, a `tokenColors` file); `VsTheme.theme()` maps `colors` onto the tokens as a total function (a key the theme lacks comes from VS Code's default for light or dark, `VsDefaults`; success, warning, error, info and muted text are moved toward the text colour just far enough to keep 4.5:1, `Colors.readable`). Five tokens were added for what the kit drew with hand-picked colours: `selected` and `selectedForeground` (the current tab, row or page, which was `border`), `fieldBackground` and `fieldBorder`, `statusBar`; `hoverShown` and `pressedShown` are the hover and press veils over `selected`, so raised controls still step on any look. `Prefs.theme` is a `ThemeChoice` (`Auto`: Modern as the appearance says; `Bundled(id)`; `Imported(file)`, round-trip law); Settings > Appearance lists the looks and has "Import VS Code theme…", a file read by `Themes.read` from a command (its includes only from its own folder), kept in `Pad.Model.imported` and read again at launch (`Settings.loadTheme`); choosing a look drops the ⌘K ⌘T syntax file, and `Pad.Model.colours(theme)` is what code is coloured with. Laws over every bundled look: text pairs keep 4.5:1, the mapping is total, hover and button laws, every pressable control hovers (`HoverLawTest`), and views name no colour (`NoColourLiteralsTest`). The host's focus ring and selection colour come from the look saved last time and stay when another is chosen; the minimap, scrollbars and current line are not themed yet.
