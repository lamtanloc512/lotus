# 89. Lotuspad's packages

> Vietnamese reader copy: [0089-lotuspad-packages.vi.md](0089-lotuspad-packages.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** All 176 classes of `lotus-pad` stood in one package, `lotus.pad`, 172 of them package-private. Most of
  them read and write the one `Pad.Model` and answer the one `Pad.Msg`; splitting those across packages would make
  the model and every message public and keep nothing apart. About half, though, never touch the model: the language
  servers' client, the Markdown reader, the editor's pure text functions, the file work. They were libraries without a
  name.

## Decision

- **The root package is the core.** `lotus.pad` holds the Model-Update-View program: `Pad` (model, messages, update),
  `PadView`, `Harness` and `HarnessView`, `Code`, the panels and views that read the model, and `Lotuspad`, the entry
  point. Its types stay package-private.
- **Subpackages are the libraries the core uses.** Each is a group with one subject:

  | Package | Holds |
  |---|---|
  | `lotus.pad.lsp` | the language servers' client and their protocol values (`Lsp`, `LspClients`, `LspPolicy`, `LanguagePort`, `Snippet`), their setup and trust (`ServerConfig`, `Trust`, `TrustFile`), the servers Lotuspad fetches and keeps (`ManagedServers`, `ServerSources`, `Managed`, `Archive`, `Checksum`, `Version`, `HttpTransport`), the JDKs and library sources (`Jdks`, `JdkSources`, `JdtlsData`, `Library`, `LibraryStore`), `TypeScripts` and `SearchPath` |
  | `lotus.pad.syntax` | the syntax colours' lexers, the language catalog and the bracket colours (`Languages`, `LanguageCatalog`, `Rainbow`) |
  | `lotus.pad.text` | the editor's pure text functions (`Search`, `Chars`, `SelectedLines`, `Occurrences`, `GoToLine`, `CopyTrim`, `Tabstops`) and `Memo` |
  | `lotus.pad.markdown` | the Markdown reader and the Mermaid diagrams (`Markdown`, `Mermaid` and its four kinds) |
  | `lotus.pad.diff` | line diffs as views draw them, the review's unfolded lines and ribbons, changes as a folder tree (`Diffs`, `Unfold`, `Ribbons`, `GitTree`) |
  | `lotus.pad.files` | the editor's file work, `.editorconfig`, exclusion globs, file icons and picked rows (`Disk`, `EditorConfig`, `Globs`, `FileSymbols`, `Picked`) |
  | `lotus.pad.look` | the desktop's appearance, the look chosen and the extensions that bring looks (`Appearance`, `ThemeChoice`, `ExtensionIndex`, `ExtensionManifest`, `Semver`) |
  | `lotus.pad.commands` | commands, key maps, the menu bar's layout and the default keys (`Command`, `CommandRegistry`, `Keymap`, `MenuBar`, `ZedKeys`) |
  | `lotus.pad.terminal` | the terminal panel's settings value and the terminals' log (`TermPrefs`, `TermLog`) |
  | `lotus.pad.agent` | the agent's port and its AgentScope engine, bots, sessions on disk, crews and a session's small values (`AgentPort`, `ScopeAgents`, `Bots`, `SessionStore`, `SessionFiles`, `SessionList`, `CrewDesk`, `TabGroups`, `Spending`, and the rest) |

- **The law.** No subpackage names a type of the root package: not by an import, not in its code, not in a fully
  qualified name, not in a `{@link}` of its documentation. The subpackages depend on each other without a cycle; today
  `terminal`, `look` and `syntax` depend on none, `lsp` on `terminal`, `text` on `lsp`, `markdown`, `diff` and
  `commands` on `text`, `files` on `lsp` and `text`, and `agent` on `lsp`, `diff` and `files`. `PackagesTest` keeps both
  (it reads the sources, so a mention in prose is allowed, a link is not).
- **Public only where called.** A type or member of a subpackage is public when the root package, another subpackage
  or a test in another package calls it; the rest stays package-private. A nested type a lambda of another package
  only infers is public too: the compiler accepts it, the JVM refuses it when the lambda is linked.
- **Where a library needed the core, the dependency was turned around.** The token legend sent to servers is
  `Lsp.TOKEN_TYPES` and `Lsp.TOKEN_MODIFIERS` (it was `Decor`'s); the keys of the settings that start a program
  (`TermPrefs.SHELL`, `ENV`, `DETECT_VENV`) are `TermPrefs`' so `Trust` can name them; `Mermaid.view` is generic in its
  message and takes the code block it falls back on (`HarnessView.mermaid` gives the transcript's).
- **Tests follow their class** into its package when they use nothing of the root package; a test that drives the
  whole program (`Lotuspad.open`, `Pad`, `Harness`) stays in the root package and imports what it tests.

## Consequences

- The root package went from 176 classes to 94; each subpackage reads as a library with one subject.
- A new class goes into the subpackage of its subject when it does not need the model; one that reads or makes
  `Pad.Model` or `Pad.Msg` goes into the root package.
- Splitting the root package further is not done by moving files: its classes share the model. Making it smaller is
  splitting the large classes (`Harness`, `HarnessView`, `Code`).
- `lotus-pad` has no `module-info`, so what is public in a subpackage is public on the class path.

## Tests

`PackagesTest`: no subpackage names a root type; the subpackages' imports have no cycle.
