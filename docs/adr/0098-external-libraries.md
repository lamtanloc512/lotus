# 98. Import paths that open, and External Libraries in the project tree

> Vietnamese reader copy: [0098-external-libraries.vi.md](0098-external-libraries.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** Command-click followed only names. An import path such as `"github.com/micro-editor/micro/v2/internal/util"` sits in a string, so it was never a link, and a server's document link for it (gopls gives a pkg.go.dev address) would open the browser, not the package's source. The folder panel (ADR 0091) showed only the JDK's sources as External Libraries. A Go, Node, Rust or Python project's libraries were nowhere in it, and `node_modules` filled the tree with thousands of folders.

## Decision

**Import paths.** `lsp.ImportPaths.at(file, text, index)` is pure. It gives the whole path an import names at a place:

- Go, inside an `import "…"` line or an `import ( … )` block;
- TS and JS: `from "…"`, `import "…"`, `import("…")`, `require("…")`;
- Python: `import a.b, c as d`, `from a.b import …`;
- Java, Kotlin, Scala and Groovy: the imported name, without `.*`;
- Rust: `use a::b`, `extern crate`;
- C, C++ and Objective-C: `#include` and `#import`;
- C#: `using`;
- Swift and Haskell: `import`;
- PHP: `use A\B` and `require '…'`;
- Ruby: `require`;
- Dart: `import '…'`;
- Lua: `require`;
- Zig: `@import`.

With the command key held over one, `Code.linked` underlines the whole path at once. It does not ask the server first, as it does for a name. A command-click (`Code.followImport`) asks for the definition at the character clicked:

- gopls goes to the package, typescript-language-server to the module's file, pyright to the module, jdtls to the type.
- A place outside the project is kept as a read-only copy (`lsp.Library`), as every definition is.
- Only when there is no definition does it ask `textDocument/documentLink` (`LanguagePort.links`, `Lsp.DocLink`; the client now declares the capability). It opens the link that holds the place as a card's link opens: `http(s)` in the browser, `file:` at its line.
- A `file:` link, or a definition, to a path not on the disk is read as a module path (`ImportPaths.files`): the path, then each ending a module path leaves out (`.ts`, `.tsx`, `.d.ts`, `.js`, `.jsx`, `.mjs`, `.cjs`), then the folder's `index` file with each. The first on the disk opens. When none is (built output not built yet, `../lib/…`), a notice says "Nothing at" the path, not a failure to open.
- A click on a package of a Java `package` or `import` line still shows its folder (ADR 0084).

**Library roots, one pure function per ecosystem.** `files.Libraries` turns a manifest's text, and the few disk facts passed in, into `Lib` values: a name, a version, a folder, a group, direct or indirect, installed, the command that installs it, and its picture.

- `go`: the `require` lines of `go.mod`, single or in blocks. `// indirect` marks indirect ones. A root is `$GOMODCACHE/<escaped path>@<escaped version>`, where `escape` writes a capital as `!` and the lower-case letter. A `replace` sends a module to another module. A module replaced by a folder (`=> ./api`, `=> ../b`) is the project's own sources, so it is left out, as Cargo's path crates are; listing it would open the user's own files read-only.
- `goSdk`: `$GOROOT/src`, with the version from `$GOROOT/VERSION`.
- `node`: `dependencies`, `devDependencies`, `peerDependencies` and `optionalDependencies`, a package in the first group that names it, under `node_modules/<name>`. The version is the one installed, else the version asked for. A name that would leave `node_modules` is dropped. `installer` reads the lockfile to name npm, pnpm, yarn or bun.
- `cargo`: `Cargo.toml`'s dependency tables, plain and `target.…`, at the versions `Cargo.lock` pins. A root is `~/.cargo/registry/src/<index>/<name>-<version>`. The other registry crates of the lockfile are indirect, in a `Cargo.lock` group. Path crates are left out. A dotted key names its crate: `serde.workspace = true` is `serde`, at the version the lockfile pins.
- `python`: each `*.dist-info` of a virtual environment's `site-packages` (`.venv`, `venv`, `env`, `.env` with a `pyvenv.cfg`), at the folder its `top_level.txt` names. A package is direct when `requirements.txt` or `pyproject.toml` asks for it (`wanted`, PEP 621, Poetry; names compared by `normalize`). The `site-packages` folder itself is listed last.
- `sorted`: groups in the order they first come, then direct before indirect, then names regardless of case.

**The shell.** `files.Ecosystems` reads each ecosystem's files and keeps what a project gave by the files' modification times (64 projects, LRU). The same files give the same list instance. It runs in a command (`Tree.libraries`) every time a project's own folder is listed: at launch and after every watcher change in that folder, so a change to `go.mod`, `go.sum`, `package.json`, a lockfile or `node_modules` reads it again. It also keeps the times of the folders a read could not see change (`Ecosystems.watched`): where each library not installed will be, and the folders at the top (`site-packages`). So after `go mod download`, `cargo fetch` or `pip install` the next read shows them installed. Go's folders come from `go env GOMODCACHE GOROOT`, asked once (at most 10 seconds; a `go` that hangs is stopped, and the answer, or the defaults, is kept), else `$GOMODCACHE`, `$GOPATH/pkg/mod` or `~/go/pkg/mod`. Another ecosystem is one more `Ecosystem` (its files, its manifests, its read) in `Ecosystems.ALL`; the tree reads only `Lib`s.

**The tree.** `Tree.Facts` keeps each project's libraries and which External Libraries rows are open (`shelves`, by id). Below a project's own entries, `PadView.shelf` puts a folded **External Libraries** row. It holds:

- the JDK, for the working project (no longer a section of its own);
- the libraries at the top of no group (the Go SDK, `node_modules`, `site-packages`);
- a row for each group, a scope row for scoped packages (`@types`);
- each library: its picture, its name, its version muted after it (and `indirect` after an indirect one's).

A library that is not installed is dimmed, with its install command muted after it and in its tooltip (`go mod download`, `npm install`, `cargo fetch`).

- `PadView.Row` carries a `Tree.Shelf`: `Plain`, `Heading`, `Group`, `Scope` and `Held`. A library's folders are keyed under the row they hang from, so a folder shown twice is two rows. A library's id names it, its version and its folder, so Python packages that share a namespace folder (`google-auth` and `google-api-core` both install `google`) are rows apart.
- A group shows at most `PadView.FOLDER_ROWS` (1,000) libraries, as a folder shows at most that many entries, then a row that says how many more, so a `Cargo.lock` of thousands of crates costs a frame no more than a thousand rows.
- A library's folders list only when opened (`Pad.Toggle`, `Pad.list`), as the project's do.
- A file under a library opens read-only: `Pad.readOnly(m, tab)` asks `Tree.shelved`, a walk up the file's folders against the libraries' roots, kept per libraries' map by identity. The check is made where text is written, not at each command: `Pad.readOnly(m, path)` refuses `Saves.save` (Save, Save As onto the file, Save with Encoding) and any `Code.applyEdit` that touches such a file (a rename, a server's own edit, Replace All), and the status bar shows Read-only for it.
- `node_modules` is left out of the project's own rows unless `project_panel.show_node_modules` is on (Show node_modules in the ⋯ menu).
- Collapse All closes the shelves too.
- Revealing a JDK package opens the External Libraries row first.

Left out here: Maven and Gradle jars. They need a jar's sources opened as a file system per dependency, which the JDK's sources do for one archive only. ADR 0100 adds them.

Laws in `ImportPathsLawsTest`:

- every index of an import's path gives the whole path, in every language above;
- the characters around it do not;
- a string on a line that imports nothing is no path;
- any text gives an answer on the index's line.
- a module path means itself first, then only files beside it named after it or its folder's `index` files, each once.

Laws in `LibrariesLawsTest`:

- each required module is one root at its escaped path, direct unless marked;
- a module replaced by a folder is no root;
- a missing module carries `go mod download`;
- escaping leaves lower case alone and keeps cases apart;
- each package is one root in its first group, with the installed version;
- each crate is one root at its locked version, direct when the manifest names it;
- normalizing is idempotent;
- each `dist-info` is one package, direct when asked for;
- any text gives an answer;
- libraries that differ in name, version or folder have different row ids (`ShelfLawsTest`);
- `sorted` is an idempotent permutation that keeps groups in order and puts direct before indirect, then names.

Tests: `ImportFilesTest` (a path without its ending, a folder's index, nothing on the disk); `EcosystemsTest` (a Node project read with installed versions, read again only after a change); headless `ImportLinksTest` (underline without a request, a definition followed, a document link followed when there is none) and `LibraryShelfTest` (groups, scopes, `node_modules` hidden and shown again, lazy listing, read-only files that neither a server's edit nor Save with Encoding changes, namespace packages side by side); pictures from `LibraryShelfTest.drawsThePanelWhenAskedTo`.
