# 58. Settings

> Vietnamese reader copy: [0058-settings.vi.md](0058-settings.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-04
- **Status:** Accepted

## Context

Lotuspad had about 25 settings on five hand-drawn pages, kept in `settings.properties`; each new one meant a field in
`Prefs`, a row in `SettingsView`, a message and a case in `Settings.update`. Zed offers several hundred under fifteen
pages, in a `settings.json` that a project's own file overrides.

## Decision

**Settings are data.** A `Setting` is a key (Zed's JSON key where Zed has the setting), a page (`Settings.Section`), a
group heading, a title, a line on what it does, a control (`Toggle`, `Choice`, `Number`, `Decimal`, `Text`, a `Text`
list), a default and a pure read and write over `Prefs`. `SettingsCatalog.ALL` joins them in page order from one class
per area: `EditorSettings`, `TerminalSettings`, `WorkbenchSettings`, `GitAiSettings`, plus the settings that keep a field
of their own in `Prefs` (`typed`). The rest live in `Options`, a map in `Prefs` of the user's values and the open
project's; a value is always one its setting allows (`Setting.normal`), the project's wins over the user's, the user's
over the default. Code reads them as `prefs.options().bool(key)`, `integer`, `number`, `text`, `choice`. A setting that
does nothing is not added.

**The dialog draws the catalog.** Zed's pages, in Zed's order: General, Appearance, Keymap, Editor, Languages & Tools,
Search & Files, Window & Layout, Panels, Terminal, Version Control, AI, Agent. A page shows what is set some other way
first (themes, providers, language servers, allowed commands, the key bindings), then its settings under their group
headings. A search field above the pages lists every setting whose title, line, key, group or page holds each word.
Switches and choices set at once (`Settings.Set`); fields and numbers set on Return (`Settings.Typed`, `Commit`), so a
half-typed value is never clamped under the cursor. General has Reset all; the Keymap page lists every command with its
keys and opens the key map file or the default bindings (`UserKeys.ShowDefaults`).

**`settings.json`.** `SettingsFile` writes `~/.lotuspad/settings.json` with what differs from the defaults, nested at
the dots, each time a setting changes, unless the file already says the same (so a file the user wrote keeps its
comments). It is read over `settings.properties` at launch and when saved in an editor: a key it leaves out goes back to
its default; an unknown key or a value of the wrong kind is named in a notification. Comments and trailing commas are
allowed. A project's `.lotuspad/settings.json` is read when the folder opens and when it is saved, and sets the
`Options` settings over the user's; the settings with fields of their own stay the user's (`.editorconfig` still rules
indentation). Open Default Settings writes every setting with its line and its values. Palette commands: Open Settings
File (⌥⌘,), Open Project Settings File, Open Default Settings, Open Default Key Bindings, Select Theme.

**What the areas made work** (each with tests, listed in the area's class): the editor's caret shapes and blink, the
current line, other occurrences, rounded selections, white space, rulers and the preferred line length, relative
numbers, the fold column and number width, scrolling past the end, scroll margins and speeds, ⌘-wheel zoom, the hover
delay, the multi-caret key, hiding the pointer, coloured brackets, auto surround, indent modes and indented paste,
comments and lists continued on Enter, line endings, Markdown files opened as previews, completions, signature help,
problems' severity and problems after the line (`lotus.api.EditorOptions`, `lotus.core.Decor`); the terminal's shell,
folder, environment, virtual environments, font, line height, caret, APCA contrast, wheel, copy on select, links in mouse
mode, bell, title and the panel's start, height and count; quitting, closing with no tabs, closing deleted files, find
and project search defaults, smart case, wrap, search on type, seeding the query, ignored files, palette history,
`file_scan_exclusions` (`Globs`), the status bar's items, tabs (bar, icons, git colours, close button side and showing,
which tab shows next, at most N), preview tabs, inactive panes, the folder and outline panels (hidden files, sort,
icons, git colours, bold folders, indent, guides, reveal); inline blame (summary, date, delay, spacing, column), git off,
status tints, diff bars, stage and restore buttons, fetching by itself, prediction globs and scopes, summaries, the plan
reminder (`AgentOptions.planReminder`), notifications, open edit and command cards, thinking, turn time, the composer's
send key and height.

**Not taken**, because Lotuspad has no such feature or it would be a subsystem of its own: the Debugger, Collaboration,
Network and Developer pages; extensions, telemetry, auto update, profiles and per-channel or per-OS settings; vim and
helix modes, which-key, base keymaps; multibuffers, sticky scroll, inlay hints, code lens, semantic tokens, LSP folding
ranges, drag-and-drop of text, completion documentation, unnecessary-code fading; a terminal that blinks or docks at a
side; a project panel docked right, auto-folded folders, drag and drop; system prompts and dialogs, window title format,
several windows, centered layout, split direction; private files; a diff against the default branch, staged hunk styles,
blame in the status bar; hiding every AI feature, sounds, keeping the machine awake, generated titles. The macOS app
menu keeps one Settings item: its items run commands by their keystrokes (ADR 0011), and these commands have none.

Tests: `SettingsCatalogLawsTest` (keys unique, defaults allowed, read back as set and made allowed, one setting moves no
other, project over user over default, the properties file keeps each), `SettingsFileLawsTest` (what is printed reads
back, reading never throws, Zed's comments and nesting, a key left out goes back to its default), `SettingsPagesTest`
(every page opens, the search, fields set on Return, Reset all, the key bindings), and each area's tests:
`EditorSettingsTest`, `EditorOptionsTest`, `DecorLawsTest`, `TextEditOptionsTest`, `RainbowLawsTest`,
`TerminalSettingsTest`, `TermLookLawsTest`, `WorkbenchSettingsTest`, `WorkbenchLawsTest`, `GlobsLawsTest`,
`GitSettingsTest`, `AgentSettingsTest`, `GitAiSettingsLawsTest`.

Fonts: `ui_font_family` and `buffer_font_family` are `Setting.Font` fields. Opening the dialog lists the font families installed on the machine off the UI thread (`SkiaText.families`, `Settings.FontsListed`); while a font field is typed in, up to eight families holding the typed text show under it, each in its own face, and a press sets one. `ui_font_family` names any family, `auvyx` for the bundled faces, or nothing for the system's (`Prefs.uiFonts`; an older file's `uiFont` still counts while it is empty); code keeps its own font. Tested in `FontSettingTest`.
