# 129. Lotus Studio's Settings page has its own design

> Vietnamese reader copy: [0129-studio-settings-design.vi.md](0129-studio-settings-design.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-11
- **Status:** Accepted
- **Context:** Studio's Settings page was drawn as Lotuspad's, and the `lotus-parity` test held it
  there pixel by pixel in ten scenes. Its rows lay loose on the page under small grey headings, a
  choice of more than four was stepped through with arrows, and its actions were filled, plain-text
  or outlined buttons with no icon, so a row's action was hard to find and a long list of choices
  could not be seen at once. The owner chose to give Studio's page its own design and let Lotuspad's
  stay as it is.

## Decision

**The page is Studio's own; parity no longer covers it.** `lotus-parity` drops its Settings scenes
(`SETTINGS` and the nine `SETTINGS_*`) and their regions, `PadParity.settingsSection` with them. The
rest of the window is still held to Lotuspad.

**A group's rows sit in a card.** `ui.settings.Actions.card` puts a group's rows in one rounded card
with a hairline edge, a faint fill and a thin line between each two; `Actions.heading` names the
group above it in the body's text size. Every section is drawn this way: the settings by group
(`SettingsView.grouped`), the General rows, the key map file (its bindings stay one bordered list),
Appearance, the language servers' switch and their list under Languages, and the provider's rows
under its name in AI.

**Choices of more than four open a menu.** Such a setting shows the choice in use and a chevron;
a press opens `ContextMenu.SettingChoice(key)` at the pointer, which `MenuView` fills with the
setting's choices in their order, the one in use checked; a pick sends `SettingsMessage.Set`. Four
or fewer stay segments, a yes or no a switch.

**Actions are hairline buttons with an icon.** `Actions.button` draws every action on the page (Open,
Reset, Check again, Sign in, Install, Remove, Add…, Import…) small, on the page's colour with a
hairline edge, the label in medium weight and, where one says what it does, an icon before it. The
main button of a dialog stays filled; the model chips stay chosen or not. A control's text is a
step below a row's title (12 px, its icon 13 px), so the buttons, the segments, a long choice's menu
row and the model chips read as controls beside the row, not as more titles.

**The page says where you are.** The header gives the section's title and a line on what it sets;
the side groups its sections (General, Appearance, Keymap; Editor, Languages & Tools, Search &
Files; Window & Layout, Panels, Terminal, Version Control; AI, Agent, Skills & MCP) with room
between the groups, on the page's own colour.

## Consequences

- Studio's and Lotuspad's Settings may now differ; a change to Lotuspad's page is not copied here
  for parity's sake, and the reverse.
- `SettingChoiceMenuTest`: a setting's menu lists every choice in order, checks the one in use and
  sets the picked one; a key that names no choice shows nothing.
- The pictures of `StudioShotsTest` (`studio-settings*`) show the page in both looks.
