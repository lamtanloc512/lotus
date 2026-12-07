# 84. The JDK's sources, in the editor and the folder panel

> Vietnamese reader copy: [0084-jdk-sources.vi.md](0084-jdk-sources.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-06
- **Status:** Accepted
- **Context:** Three faults showed in the packaged app on a Java project, none of them with Lotuspad run from Maven.
  - **No definition.** A first import by jdtls stopped halfway (an exception while configuring a module). Its modules kept a `.project` with Maven's nature and no Java nature. Every later start found the project imported and never configured it again, so every hover and definition in the project came back empty, launch after launch.
  - **Decompiled JDK classes.** The JDK's classes showed decompiled: jdtls compiled against the runtime the app ships, which is trimmed and has no `lib/src.zip`.
  - **No way into the JDK.** There was no way to browse the JDK's packages, or to go to one from a `package` or `import` line.

## Decision

**A half-imported jdtls workspace is thrown away.** Before starting jdtls, `LspClients` asks `JdtlsData.halfImported(root)` for modules three folders deep whose `.project` meets all three conditions:

- jdtls wrote it (its `__CREATED_BY_JAVA_LANGUAGE_SERVER__` filter);
- it names Maven's or Gradle's nature and not Java's;
- the module beside it has `src/main/java` or `src/test/java`.

If there is any, jdtls's data folder for the project is deleted and the project is imported anew. A reproduction (those `.project` files and that data folder) gave no definition before, and gave the definition and the hover after.

**jdtls compiles against the machine's full JDKs.** `Jdks.find` looks in these places:

- `JAVA_HOME`;
- `/Library/Java/JavaVirtualMachines` and `~/Library/Java/JavaVirtualMachines`;
- SDKMAN, `~/.jdks`, `/usr/lib/jvm`;
- the Windows JDK folders.

`Jdks.runtimes` keeps one JDK per execution environment: one with `lib/src.zip` before one without, then the newest. It marks the newest environment default. `Jdks.with` puts the list in the initialization options' `settings.java.configuration.runtimes`, unless the user's `servers.json` gives runtimes. `IllegalArgumentException` opened as 551 characters, decompiled, before; after, it opens as its source, 3,483 characters with its Javadoc.

**External Libraries.** When the Java server says it is ready, Lotuspad asks it for `java.lang.Object`. The new port method `LanguagePort.typeSource` asks `workspace/symbol` for the qualified name and keeps the copy of the one exact match. The address jdtls gives names the JDK it compiles against (`…?=project/%5C/…/jdk%5C/lib%5C/jrt-fs.jar…`); `JdkSources.home` reads it. That JDK's `lib/src.zip` is opened read-only as a file system (`JdkSources.open`, once per JDK) and held in `Servers.State.jdk`, which is one of:

- `Unknown`;
- `Asking`;
- `Found`;
- `None`.

A failed ask goes back to `Unknown`, so the next ready status asks again.

- The folder panel shows it after the project, under an External Libraries label, as `JDK 25.0.4`. Its folders list and open as the project's do (`Pad.Toggle`, `Pad.list`).
- A file there opens its type's source through the server (`Code.OpenJdkFile`, `typeSource`), so the tab is a read-only library copy in which hover and Go to Definition work. A tab is never a path inside the archive: `Pad.Open` of one is turned into `OpenJdkFile`.
- Rows of the JDK have no git tint, no context menu, and no multiple selection (paths of another file system cannot be relativized against the project). The folder watcher follows only the disk's folders.
- A command-click on a package of a `package` or `import` line (`JdkSources.packageAt`: the segments up to the one clicked; a type's segment of an import, one starting with a capital, still goes to its definition) reveals the folder. It looks in the project first: the folder of an indexed file whose path ends with the package's, preferring one right under `java`, `kotlin`, `scala` or `groovy`. Then it looks in the JDK's modules (`JdkSources.folder`). The reveal is `Menus.RevealInPanel`, which now also takes a path of the JDK's sources and opens the panel.
- Holding the command key over such a package underlines it at once, without asking the server, which has no definition for a package (2026-12-07).

**Laws** (jqwik):

- `JdtlsDataTest`: a `.project` is half imported exactly when jdtls wrote it, it names a build tool's nature and not Java's, and its module has sources.
- `JdksLawsTest`: one runtime per environment, the best JDK of each, the newest environment default; the user's runtimes and every other option stay; nothing is added without a JDK.
- `JdkSourcesLawsTest`:
  - a `package` line names the prefix up to the segment clicked;
  - an import names its package segments and nothing on its type's;
  - a line of another kind names nothing;
  - a source's path is its package and type;
  - a jdtls address reads back the JDK folder it was made from.
- `ExternalLibrariesTest`, headless, with a JDK folder and a `src.zip` made by the test:
  - the panel shows the JDK once the server is ready;
  - its folders list;
  - a file opens read-only as its type's source;
  - a command-click on an imported package reveals the JDK's folder, and on the file's own package the project's;
  - a command-click on an imported type still asks for its definition;
  - holding the command key over an imported package underlines it at once.
- `drawsThePanelWhenAskedTo` renders the panel light and dark.

## Consequences

- The JDK the panel shows is the one jdtls compiles the project against, not a guess from the build file.
- A project imported halfway heals on the next start, at the cost of a full import, about a minute for a large project.
- Without a JDK on the machine, or with none that has `lib/src.zip`, behaviour stays as before: classes are decompiled, and there is no External Libraries.
- Libraries other than the JDK (Maven and Gradle jars) are not in the panel yet; their classes still open through Go to Definition.
- The first question to jdtls can wait up to 30 s while it indexes a large project; it runs in a command, off the UI thread.
