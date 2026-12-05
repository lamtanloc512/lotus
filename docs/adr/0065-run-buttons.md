# 65. Run buttons

> Vietnamese reader copy: [0065-run-buttons.vi.md](0065-run-buttons.vi.md). Keep both in sync in the same commit.

- **Date:** 2026-12-05
- **Status:** Accepted
- **Context:** Running a program or one test meant typing its command in a terminal, or picking a whole-project task from Run Task.

## Decision

**In the framework.** An editor takes buttons in its gutter: `editor.gutterButtons(List<GutterButton<M>>)` (`lotus.api.GutterButton(line, icon, color, onPress)`, in `Node.Editor.Inline`). A button is drawn over its line's number, right-aligned where the numbers end, as wide as two digits or a line's height, whichever is more, and that number is not drawn. So the text never moves when buttons come and go, as for gutter marks. A press on it sends its message (`Interaction.inlinePress`), the pointer over it is the pointing hand and lights it, and a press beside it is a press on the gutter as before. A button on a line a fold hides, past the last line, or in an editor without line numbers is not drawn. `Interaction.GutterView.buttons` carries them to the painter (`GutterIcon`).

**In Lotuspad.** `Runnables.find` reads a file's text, by its language, for what it can run, each with its line, kind (`MAIN`, `TEST`, `SUITE`), name, owner and package:

- Java: a static `main(String[])` or an instance `main()` as Java 25 allows; JUnit and jqwik tests (`@Test`, `@Example`, `@Property`, `@ParameterizedTest`, `@RepeatedTest`, `@TestFactory`, `@TestTemplate`) followed by their method; a class with tests is a suite. Strings and comments are blanked first, and braces give the depth.
- Kotlin: `fun main`, and `@Test` functions, back-quoted names too.
- Python: the `__main__` guard, `test_` functions, `Test` classes.
- Go: `func main` in `package main`, and `TestX(t *testing.T)`.
- Rust: `fn main` and `#[test]` (or `#[x::test]`) functions.
- JavaScript and TypeScript: `test`, `it` and `describe` with a literal name.

The result is cached by the text's instance (`Runnables.cached`), so a view drawn every frame reads a text once. Each line gets a play button in the theme's success colour in the focused editor (one per line). The setting `gutter.runnables` (Editor › Gutter, on by default) turns them off.

A press sends `Runnables.Run`. A command reads the build around the file, from its folder up to the project (`Runnables.project`). Maven's top and nearest module, and Gradle's, with their wrappers, are found first, then Cargo, `go.mod` and `package.json` (its text). Then the pure `Runnables.plan` gives the tab's title, the folder and the command:

- Maven: `mvn -q [-pl module -am] test '-Dtest=Class#method' -Dsurefire.failIfNoSpecifiedTests=false`; a main is compiled, then run with `exec:java -Dexec.mainClass=…`.
- Gradle: `[:module:]test --tests pkg.Class.method`, and `run` for a main.
- No build: Java's source launcher for a Java main. A JVM test with no build cannot be planned and says so.
- pytest `file::Class::test`; `go run` and `go test -run '^Name$' ./dir`; `cargo run [--bin x]` and `cargo test name`; Vitest, Jest or `node --test` by what `package.json` names.

Every name is quoted with `Tasks.quote`. The command runs in a new terminal tab (`Terminals.Run`) and is kept as the last task, so Rerun Last Task runs it again.

**While it runs.** A command's screen starts with the folder it runs in (home as `~`, dimmed) and the command line after `$`, bold, without the shell's `-lc` wrapper (`Terminals.header`), and ends with "Process finished with exit code N" (`Terminals.footer`); `Consoles.run` writes both into the screen, so they scroll and copy with the output. Its tab spins (`Kit.tabSpinner`) and its bar says Running with a Stop button (`Terminals.Stop`, which ends the program and keeps the tab); a command's tab keeps the title it was run by, whatever title the program sets. The run's gutter button turns into a stop square in the destructive colour while a running tab bears the run's title (`Runnables.title`), and a press stops it; when it ends, the play button comes back. Every task run in a terminal tab gets the same header, spinner and Stop.

Laws in `GutterButtonsTest` (a button stands on its line's number, a press sends its message, the text does not move) and `RunnablesLawsTest` (a Java class's tests are exactly its annotated methods, in order, with the class as a suite when it has any; every runnable's line holds its name; a Maven test command names the class and method); headless in `RunnablesTest` (the button stops its own run) and `TerminalsTest` (header, footer, Running, Stop).
