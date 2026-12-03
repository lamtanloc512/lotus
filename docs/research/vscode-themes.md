# VS Code themes as Lotus looks

> Vietnamese reader copy: [vscode-themes.vi.md](vscode-themes.vi.md). Keep both in sync in the same commit.

Decision (2026-12-03): Lotuspad draws with VS Code's own default themes, **Light Modern** and **Dark Modern**, because the
Auvyx (zinc) look was hard to read: pale greys on white, muted text near 4.5:1 on the grey of the window, and code in three
colours. The Auvyx look stays as a choice, named **Lotus**.

## What ships

`lotus.kit.Look` pairs the tokens the kit draws with (`Theme`) and the colours code gets (`SyntaxTheme`). `Look.bundled()`
lists, in the picker's order: Light Modern, Dark Modern, Light+, Dark+, Lotus Light, Lotus Dark. The four VS Code themes are
the unchanged files of `microsoft/vscode`, `extensions/theme-defaults/themes/` (MIT; the licence is in `lotus-kit/NOTICE`):
`light_modern.json` includes `light_plus.json`, which includes `light_vs.json`; the dark ones likewise. They sit in
`lotus-kit/src/main/resources/lotus/kit/themes/`.

`lotus.kit.VsTheme.parse(file, fallbackName, files)` is the pure reader: JSON with comments and trailing commas, `include`
followed through `files` (the text of a relative path, or nothing), the parent's `colors` overlaid by the child's and its
`tokenColors` first, `tokenColors` given as a path read from a file too, the kind (`type`, else the editor background's
luminance). A file it cannot read is an error that names it; includes nest at most 8 deep. Lotuspad's `Themes.read` is the
shell: it reads the file and what it includes (inside the file's own folder, at most 4 MB each) from a command.

## The default and the choice

`Prefs.theme` is a `ThemeChoice`: `Auto` (the default), `Bundled(id)` or `Imported(file)`. `Auto` is Light Modern or Dark
Modern, as the appearance says (System, Light or Dark; System is the host's, as before). A bundled look is that look
whatever the appearance. An imported file is read when chosen and at each launch (`Settings.loadTheme`), applies both the
window's colours and the syntax colours, and is Modern until it has been read; if it cannot be read there is a notice.
Choosing a look drops the syntax file opened with ⇧⌘T, so code follows the look. The workbench font and its size are the
user's and apply to every look (`Look.with(fonts, scale)`). Saved as `theme=auto | light-modern | … | file:/path.json`.

## The mapping

`VsTheme.theme()` takes, for each token, the first key the theme sets; a key it does not set comes from VS Code's own default
for that kind of theme (`VsDefaults`: the light or dark value of colorRegistry and the workbench parts), so every theme
gives every token, however little it says. Radius, spacing and fonts stay Lotuspad's. Colours with alpha are composited over
the page (the window's grey over the page too), so surfaces are opaque.

| Token | VS Code keys, first set wins |
|---|---|
| `background` (also the editor's page) | `editor.background` |
| `foreground`, `cardForeground`, `accentForeground` | `editor.foreground`, `foreground` |
| `muted` (the window's grey) | `sideBar.background`, `titleBar.activeBackground`, `activityBar.background` |
| `card` (cards, menus, popovers) | `editorWidget.background`, `menu.background`, `dropdown.background` |
| `mutedForeground` | `descriptionForeground` unless it equals the text colour (Light Modern's does), then `tab.inactiveForeground`, `activityBar.inactiveForeground`; made to read |
| `accent` | `list.hoverBackground` |
| `primary`, `primaryForeground` | `button.background`, `button.foreground` |
| `secondary`, `secondaryForeground` | `button.secondaryBackground` and `button.secondaryForeground`; when that fill is see-through (Dark Modern's is `#00000000`), `badge.background` and `badge.foreground` |
| `border` | `panel.border`, `editorGroup.border`, `sideBar.border` |
| `input`, `fieldBorder` | `input.border`, `dropdown.border`, `checkbox.border` |
| `fieldBackground` | `input.background`, `dropdown.background` |
| `ring` | `focusBorder` |
| `selected`, `selectedForeground` (the current tab, row or page) | `tab.selectedBackground`, `modernActivityBarItem.activeBackground`, `list.inactiveSelectionBackground`, `tab.activeBackground`; `tab.selectedForeground`, `tab.activeForeground` |
| `statusBar` | `statusBar.background`, but the window's grey when text would not read on it (Dark+'s status bar is blue, made for white text) |
| `success` | `gitDecoration.addedResourceForeground`, `editorGutter.addedBackground`, `terminal.ansiGreen`; made to read |
| `warning` | `editorWarning.foreground`, `list.warningForeground`, `terminal.ansiYellow`; made to read |
| `destructive` | `editorError.foreground`, `errorForeground`, `terminal.ansiRed`; made to read |
| `info` | `editorInfo.foreground`, `textLink.foreground`, `terminal.ansiBlue`; made to read |

The editor's own colours go into the look's `SyntaxTheme` (filled from the same keys and defaults): text (`editor.foreground`),
page (`editor.background`), selection (`editor.selectionBackground`), indent guides (`editorIndentGuide.background1`) and
line numbers (`editorLineNumber.foreground`), with the theme's `tokenColors` as scope rules.

"Made to read" is `Colors.readable(ink, foreground, page, card)`: the colour moves toward the text colour in twentieths just
far enough to keep 4.5:1 on the page and on cards, or all the way. Gutter greens and error reds are made for a bar or a glyph,
not for small text, and without this the git tints in the folder panel and the `+1 −1` counts would be hard to read (Light
Modern's `#2EA043` becomes `#337D40`). The theme's own text, button and selection colours are never adjusted.

Where the hover and press colours come from is not the theme: `Kit.hover()` and `pressed()` are veils of the text colour
(black or white with an alpha), as before, so they show on the page, on a card and on the window's grey for any theme. The
raised states (`hoverShown`, `pressedShown`) are those veils over the theme's `selected` colour.

What is not themed yet: the minimap, scrollbars, the caret and the current line are drawn by `lotus.render` from
`RenderOptions` (text, background and the focus ring, which is also the selection's colour), which a host fixes when it
opens the window; Lotuspad opens it in the colours of the look saved last time, so the selection and ring match at launch and
keep that colour when another look is chosen. The terminal's ANSI palette is VS Code's own for a light or dark page.

## Laws

Tested over every bundled look (`VsThemeLawsTest`, `ThemeTest`, `HoverLawsTest`, `ButtonLawsTest`, `HoverLawTest`):

- every token is set, and the look is dark exactly when its page is dark;
- text keeps 4.5:1 on its ground: foreground on page, card text on card, muted text on page, card, grey and status bar,
  primary text on primary, secondary text on secondary, accent text on accent, selected text on selected, and success,
  warning, error and info on the page; there are no exceptions in the bundled looks;
- the mapping is total: any set of keys, from none to forty random ones with random colours and alphas, gives a theme with
  opaque surfaces, and the meaning colours read whenever the text colour does (`readable` never moves an ink that already
  reads, and reads as well as its target, up to 4.5:1);
- includes merge base first, so the child wins; a missing or looping include is an error;
- hover, press and the raised hover are visible steps on the page, a card and the grey, for every look; every control that
  can be pressed in Lotuspad has a visible hover in every look, including Settings and its theme list;
- the saved choice reads back as written, and a source scan (`NoColourLiteralsTest`) finds no colour named in the kit or in
  views outside `Theme`, `VsTheme`, `VsDefaults`, the terminal palette and the lexers' kind marks.

## Measured contrast

WCAG 2 contrast ratios of every pair the laws check, per bundled look (text must reach 4.5). The tightest are Dark Modern's
primary text on primary (white on `#0078D4`, 4.53, VS Code's own button) and Light+'s (white on `#007ACC`, 4.51).

| Pair | Light Modern | Dark Modern | Light+ | Dark+ | Lotus Light | Lotus Dark |
|---|---|---|---|---|---|---|
| foreground on background | 11.20 | 10.26 | 21.00 | 11.25 | 19.90 | 18.97 |
| card text on card | 10.55 | 10.15 | 18.93 | 10.33 | 19.90 | 18.36 |
| muted text on background | 6.19 | 6.08 | 6.19 | 6.85 | 5.28 | 5.73 |
| muted text on card | 5.83 | 6.01 | 5.58 | 6.29 | 5.28 | 5.55 |
| muted text on muted | 5.83 | 6.55 | 5.58 | 6.29 | 4.80 | 5.19 |
| primary text on primary | 6.31 | 4.53 | 4.51 | 6.40 | 17.72 | 16.97 |
| secondary text on secondary | 8.89 | 5.83 | 5.49 | 10.92 | 16.44 | 14.50 |
| accent text on accent | 10.01 | 8.64 | 17.14 | 9.36 | 18.10 | 17.18 |
| success on background | 5.06 | 4.89 | 5.29 | 7.27 | 4.95 | 11.13 |
| warning on background | 5.10 | 7.14 | 5.16 | 7.22 | 5.03 | 11.49 |
| destructive on background | 4.91 | 4.92 | 5.15 | 4.96 | 4.77 | 6.85 |
| info on background | 6.31 | 6.65 | 5.30 | 5.43 | 6.83 | 7.51 |
| selected text on selected | 10.16 | 11.82 | 10.16 | 11.82 | 14.38 | 12.83 |
| muted text on status bar | 5.83 | 6.55 | 5.58 | 6.29 | 5.01 | 5.47 |
