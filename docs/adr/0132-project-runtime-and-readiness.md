# 132. A JDK per project, and a red mark while a project is not ready

> Vietnamese reader copy: [0132-project-runtime-and-readiness.vi.md](0132-project-runtime-and-readiness.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-13
- **Status:** Accepted
- **Context:** Lotus Studio built every project with whatever the host gave: the Java server got
  Studio's own `JAVA_HOME` and marked the newest JDK default, and terminals got the login shell's
  `JAVA_HOME`. A project that needs JDK 17 on a machine whose default is 25 (or the reverse) did
  not build, and nothing said why. The panel already knew of libraries that were not installed
  (ADR 0098, 0100), but only as muted rows under External Libraries.

## Decision

**A project names its JDK as `java.home`.** A per-project setting (Settings › Languages & Tools ›
Java › JDK), kept in the folder's `.lotuspad/settings.json`; empty means the login shell's
`JAVA_HOME`, else the newest JDK found. It is the project's terminals' and tasks' `JAVA_HOME` unless
`terminal.env` sets one, and a `JAVA_HOME` the setup adds puts its `bin` first on `PATH`
(`Shells.environment`). The Java server reads it from the same file when it starts and hands jdtls
that JDK as its environment's runtime and the default (`Jdks.runtimes(jdks, preferred)`); choosing
a JDK writes the file (`WriteProjectSetting`, `SettingsJson.with`) and restarts the servers.

**What a folder needs is one pure rule.** `domain.files.Runtimes` holds the JDKs found (by
`Jdks.find`, kept 15 s), the fallback, the release each build folder requires (`JavaVersions`:
`maven.compiler.release`, `.source`, `.target`, `java.version`, a compiler `<release>`; Gradle's
`JavaLanguageVersion.of`, `jvmToolchain`, `sourceCompatibility`, `targetCompatibility`,
`jvmTarget`), and the chosen `java.home` resolved through links. It lives in the folder's `Facts`
and is read again by the `RuntimesFollowFolder` reaction when the folder opens, its modules change,
a build file changes or `java.home` changes. `domain.runtime.Readiness.needs` joins it with the
libraries: one need per install command among a project's libraries not installed (that command its
fix), then a need when the JDK in use is older than the highest release required, or the chosen one
is not there, or none is found.

**The mark is red, in two places.** While a folder needs anything, the status bar shows a red dot
and "Not ready", and so does the folder panel's title row; otherwise a Java project's bar shows the
JDK it uses. Either opens one menu (`ContextMenu.Readiness`): the needs, each running its fix in a
terminal tab in its project's folder (`RuntimeMessage.Fix`), then the JDKs, newest first, the one in
use checked and those too old said so, then the project's settings file.

## Consequences

- A project builds with the JDK it asks for in Studio's terminals and in the Java server without
  touching the user's shell.
- A build whose release comes only from a parent POM outside the folder, a property reference or a
  toolchains file requires nothing as far as Studio can tell; the mark does not show for it.
- The Java server restarts on every choice, with the other servers.
- Laws: `JavaVersionsLawsTest`, `ReadinessLawsTest`, `RuntimeHandlerTest`, `JdksLawsTest` (the
  preferred JDK is the one default), `SettingsJsonLawsTest` (setting one key keeps the others),
  `ShellsTest` (a `JAVA_HOME` added leads the `PATH`).
