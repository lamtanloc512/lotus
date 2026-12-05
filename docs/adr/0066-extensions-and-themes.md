# 66. Extensions and colour themes

> Vietnamese reader copy: [0066-extensions-and-themes.vi.md](0066-extensions-and-themes.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** A look other than the bundled ones meant importing one VS Code theme file at a time. Thousands of colour themes already ship as VS Code extensions, many of them on Open VSX, an open registry. Lotuspad needs a way to install them, keep them, show what they look like before installing, and switch between them quickly. Editor extensions (languages, grammars, code that runs) are out of scope for now.

## Decision

**What an extension is.** `ExtensionManifest` reads two shapes of manifest:

- a VS Code extension's `package.json`, where `publisher.name` makes its id;
- Lotuspad's own `lotus-extension.json`, which adds `lotus`, the range of `ExtensionManifest.API` versions it is written for.

Both name what they give under `contributes.themes`, with VS Code's keys, so one theme file serves both. Reading is pure. It names every mistake at once, never throws, and rejects any path that leaves the extension's folder. A manifest is at most 1 MB. Only colour themes are used. Icon themes and everything else an extension contributes are ignored. `Semver` orders versions and reads ranges (`^1.0.0`, `>=1.2`).

**Where they are kept.** The user's extensions live in `~/.lotuspad/extensions` (`Extensions.Folder`):

- One folder per extension, named `id-version`, and `extensions.json` beside them (`ExtensionIndex`: each one's id, version, folder, whether it is on, and where it came from: a file or folder the user chose, or Open VSX).
- An install takes a `.vsix`, a `.lotusext` (a zip of the extension's folder) or a folder. It unpacks into a staging folder, within 256 MB and 20,000 entries. It reads and checks the manifest there, then moves the folder into place and writes the index. A failed install leaves what was there. Installing an id again replaces it, and the new one is on.
- Uninstalling removes the folder and the entry.
- A theme is read with `VsTheme` into a `Look` when it is put on, never in a view.
- `ThemeChoice.Installed(id, label)` names an installed theme in the settings as `ext:<id>:<label>`. It is read again at launch; if its extension is gone, the look falls back to Modern with a notice.

**Settings, Appearance.**

- The Theme list shows the installed themes beside the bundled ones, each with its preview.
- An Extensions block lists what is installed, with Remove. It has Install Extension… (a `.vsix` or `.lotusext`) and Install from Folder….
- Installing puts on the package's first theme and says so in a notification.
- The installed list (`Settings.Shelf`) is read off the UI thread when the page opens.

**Open VSX (`Gallery`).** Find Themes on Open VSX… opens a search of `https://open-vsx.org`, most downloaded first:

- **Search.** Typing rests 350 ms before it runs, and an answer to an older search is dropped (`Browse.attempt`). Open VSX's Themes category also holds icon themes and other extensions, and its search does not say which is which. So the `package.json` of every result is read at once, each on its own virtual thread, and only those giving a colour theme are listed. What each version gives is remembered (`OpenVsx.Known`, 512 versions, least recently asked forgotten), so searching again costs one request. A manifest that cannot be fetched keeps its result, so a slow answer hides nothing.
- **Details.** A press on a result opens its details: the publisher, version, downloads, a verified badge, date, size, licence, tags and the README (Markdown, at most 400 lines). Each of its themes is drawn as a small editor sample, read from the package in a temporary folder that is removed after. A press on a sample installs the package with that theme on.
- **Install.** Before downloading, the package's `package.json` must name a colour theme. The download stops past 64 MB, and its SHA-256 must match the one the registry publishes. A README is fetched only from the registry's own host over HTTPS. A repository link is shown only when it is HTTPS.

**Select Color Theme (`ThemePicker`, ⌘K ⌘T, Ctrl+K Ctrl+T).** A picker over the window lists Follow system, the bundled looks, the installed themes and the imported file in use. Typing filters by name, then by the line about each theme.

- The chosen row is worn at once, so ↑ ↓ and typing preview it on the whole window without saving.
- Enter or a click keeps it and saves the settings.
- Escape or a click outside puts back the theme, appearance, imported look and tab syntax colours worn before.
- It is also in the command palette. It has no menu item, because the menu bar presses only one-stroke keys.
- Use Tab's Theme for Syntax Colours, which had that key, runs from the palette.

Laws:

- `ExtensionManifestLawsTest`: reading a rendered manifest gives it back; every path stays inside the folder; reading never throws.
- `ExtensionIndexLawsTest`: render then parse is the identity; one entry per id, sorted; adding then removing an id is removing it.
- `SemverLawsTest`: parsing a version's text gives it back; the order is total and agrees with `equals`; a range parses from its text; `^v` and `>=v` accept `v`.
- `GalleryTest`: reading an answer or details never throws; the known answers stay within their bound; a search leaves out extensions without a colour theme; a fetch whose digest differs, or that gives no colour theme, or is too large, is refused.
- `ThemePickerTest`: opening and then Escape leaves the settings, the imported look and the syntax colours as they were and saves nothing; Enter saves the chosen row.

Headless tests: `ExtensionsTest`, `ExtensionThemesTest`, `ThemesTest`.
