# 100. A Java project's jars under External Libraries

> Vietnamese reader copy: [0100-jvm-libraries.vi.md](0100-jvm-libraries.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-08
- **Status:** Accepted
- **Context:** External Libraries (ADR 0098) showed Go, Node, Cargo and Python libraries. For a Maven or Gradle project it showed only the JDK. 0098 left the jars out: each needs its sources opened as a file system, and the JDK's sources did that for one archive only.

## Decision

**Where the list comes from: the Java server.** A spike against the managed jdtls (1.64.0) on this repository showed:

- jdtls lists `java.project.getAll` and `java.project.getClasspaths` among its `executeCommandProvider` commands.
- `getAll` answers the 13 module projects of the reactor.
- `getClasspaths` with a module's address and `{"scope":"test"}` answers in milliseconds once the server is ready. For `lotus-pad` it gave 93 entries: 80 jars of `~/.m2` and 13 output folders of the module and the reactor modules it uses (`target/classes`, `target/test-classes`). `modulepaths` was empty.
- The aggregator's own address (`packaging pom`) answers an error.

So the class path is jdtls's:

- It is resolved: direct and transitive dependencies, for Maven, Gradle and plain projects alike.
- It needs no build tool run by Lotuspad.
- It matches where the JDK row already comes from.

A Maven reader (`mvn dependency:list`) was not built. Its cost: a JVM started per read, and Maven only.

- `lsp.Classpaths` is pure. `projects` keeps the addresses of `getAll` that are the folder or inside it, in order. `entries` keeps each path of `classpaths` and `modulepaths` once. `union` joins the modules' entries, each once, first first.
- `LanguagePort.classpath(folder)` is the shell. `LspClients` asks the Java server running for the folder, never starting one, and only when it lists both commands. A module the server cannot answer for gives no entries.
- **Each project shows only its own libraries.** `classpath(folder)` keeps the server's projects inside that folder, so another project's modules, or the server's invisible project, never join it.

**The list: pure values.** `files.Libraries.jvm(classpath, caches, exists, folders)` gives one `Lib` per distinct archive, in the order first named. A folder (a module's output) is no library. A library row opens its sources jar when `exists` says it is beside the jar, else the jar.

| Where the jar is | Group | Name | Missing jar | Missing sources |
|---|---|---|---|---|
| Maven's repository: `<group path>/<artifact>/<version>/<artifact>-<version>[-<classifier>].jar` | `Maven` | `group:artifact`, `:classifier` after it | `mvn dependency:resolve` | `mvn dependency:sources` |
| Gradle's cache: `<group>/<artifact>/<version>/<hash>/<file>` | `Gradle` | `group:artifact` | `gradle dependencies` | none; its sources jar is found under another hash (`folders`) |
| anywhere else | `Jars` | its file's name | | |

- The version is muted after the name, as for the other ecosystems.
- A missing jar is dimmed with its command, as 0098 does.
- A library without sources shows its classes. Its tooltip names the command that fetches them; nothing is written in the row, so a project with no sources downloaded is not a column of hints.
- All are direct: the class path does not say which are transitive.
- `Libraries.localRepository` reads `<localRepository>` from `settings.xml` (`~` and `${user.home}`, comments skipped). `Ecosystems.caches` takes `maven.repo.local`, else that, else `~/.m2/repository`; and `$GRADLE_USER_HOME` or `~/.gradle`, then `caches/modules-2/files-2.1`.

**When it is read.** `Tree.libraries(project, port)` runs `Ecosystems.read(project, classpath)` in a command:

- when the project's folder is listed, as before;
- when a folder holding `pom.xml`, `build.gradle(.kts)` or `settings.gradle(.kts)` inside a shown project is listed (the watcher lists an open folder again when a file in it changes);
- when the Java server first says it is ready.

The jar facts (is the jar there, are its sources) are asked again at each read, about two file checks a jar. The same ecosystems' list and the same jar list give the same list instance, so `Facts.libraries` keeps the tree's facts unchanged. Nothing of this runs in a view.

Left out: a module whose `pom.xml` changes while its folder is closed is read again at the next listing of a folder with a build file, or the next ready.

**Browsing a jar: `files.Archives`.** It is the many-archive form of `JdkSources.open`:

- A library's row lists its archive: `Pad.list` asks `Archives.listed`, which opens a `.jar` or `.zip` on the disk as a read-only zip file system and lists its root. The listing is kept under the jar's own path, so the row's open state is the jar's.
- Archives open lazily, when their row is first opened. At most 32 stay open (an LRU), and one that falls out is closed.
- A path of a closed archive comes back as the same entry of the archive opened again (`Archives.live`, by the entry's `jar:` address). So a folder row shown before the archive was closed still lists.
- The JDK's `src.zip` stays opened by `JdkSources`, once and never closed, because the JDK row is in the model.
- Entries of an archive are not watched, are not peeked into for compact packages, and are told to no server (`LspClients.language` answers nothing for a path off the disk).

**Opening a file of a jar.** A tab is always on the disk:

- A `.java` or `.class` entry names a type (`Archives.type`: the path's segments, an inner class's `$…` cut). It opens through `LanguagePort.typeSource`, as the JDK's files do (ADR 0084). jdtls gives the attached sources or its class file contents, kept as a read-only `Library` copy, so hover and definitions work in it.
- Any other entry (`META-INF/MANIFEST.MF`, a `.properties`), or a type the server does not know, is copied as it is by `LanguagePort.keepEntry` into the same store (`~/.lotuspad/sources/jar/<jar>/<hash>/<name>`, a `.class` keeping its name). It opens there read-only. A `.class` with no source therefore opens as `Pad.Tab.Other`.
- A tab on a zip path was tried first. It broke code that takes a tab's path to be on the disk (the breadcrumbs' `relativize`, the watcher's sorted set), so it is not done.

**Checked on a real Gradle build.** A build of a root `settings.gradle` and one `app` subproject (Gradle 9.2.0 by its wrapper's properties, guava 33.3.1-jre and slf4j-api 1.7.30), opened through `LspClients` with the managed jdtls 1.64.0 and the settings Lotuspad sends, was imported with no further setting in about 9 s. `getAll` and `getClasspaths` gave `app/bin/main` and 8 jars from `~/.gradle/caches/modules-2/files-2.1`. `Ecosystems.read` made them 8 libraries in `Gradle` (guava and its 6 dependencies, slf4j-api), each with its `-sources.jar` from another hash except `listenablefuture`, the empty jar, which has none. The output folder is no library.

**Where the rows sit.** Every row of External Libraries (the heading, a group, a jar's own row) starts its indent at the kit's `DEFAULT` padding, as a folder's row does, and puts the icon gap after the chevron, not before it. The hairline under a row starts 7 px into its level, so it covers the middle of the 14 px chevron above it at every depth, under a jar as under a folder (`JvmLibraryShelfTest.theGuidesUnderAJarsFoldersRunFromTheirParentsChevronAsUnderAnyFolder`). The JDK's row is under the first open project that holds a JVM build module (`PadView.javaProject`), else under the working project, so a Go project open beside a Maven one shows no JDK.

**Cost.** The rows are the shelf's (0098): a group shows at most `PadView.FOLDER_ROWS` libraries, and a jar's entries list only when opened. `TreeBench --jars 300` (a Maven project whose server gives 300 jars, the `Maven` group open, 304 rows) costs what `--crates 300` costs, on this branch and before it. Warm rounds on an Apple Silicon Mac: a frame that rebuilds every row 2.9 to 3.5 ms (crates: 3.1 to 3.6 ms here, 3.2 to 3.6 ms before), a frame that keeps them 0.83 to 0.97 ms (crates 0.85 to 0.93, before 0.91 to 0.93), `rows()` 12 to 14 µs (crates 10 to 12, before 12 to 13).

Laws in `JvmLibrariesLawsTest`:

- each distinct jar of the class path is one library, and a folder is none;
- a Maven jar is `group:artifact` (and its classifier) at its version, in `Maven`;
- the sources jar is opened when it is there, else the jar, and the hint is the command for what is missing;
- a Gradle jar finds its sources under another hash;
- distinct coordinates are distinct libraries;
- any class path gives an answer.

Laws in `ArchivesLawsTest`:

- a source or a class (inner or not) is its package and type;
- another file, `package-info`, `module-info` and `META-INF` hold none;
- an archive is named by its file's name alone, regardless of case.

Examples: a closed archive's path reads again; at most `KEPT` stay open.

Laws in `ClasspathsLawsTest`:

- the projects inside the folder are kept in order, those beside it (`/work/app-x`) and elsewhere are not;
- the entries are each path once in order;
- the union keeps each entry once;
- any text gives an answer.

Headless `JvmLibraryShelfTest`, on a Maven project with a fake `~/.m2` and a port that answers the class path:

- the Maven group lists gson, slf4j and a missing junit, and no module folder;
- only the working project has libraries;
- gson's row opens its sources jar only when pressed;
- `Gson.java` opens through the server, read-only;
- `MANIFEST.MF` and `Logger.class` open as read-only copies, and opening one twice gives one tab;
- listing the project's folder asks for the class path again.

Pictures come from `drawsThePanelWhenAskedTo`.
