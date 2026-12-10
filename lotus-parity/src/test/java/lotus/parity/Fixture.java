package lotus.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The folder both apps open: a small Java project in a git repository with one commit, then a
 * changed file and a new one, so the Git page, the folder panel's tints and the gutter have
 * something to show. Its name is fixed, so both windows show the same title.
 */
final class Fixture {

  /** The file open in both apps. */
  static final String FILE = "src/demo/App.java";

  /** What the terminal scene runs: the same lines in both apps. */
  static final String TASK = "printf 'Compiling 3 files\\n\\033[32mBUILD SUCCESS\\033[0m\\n'";

  private Fixture() {}

  /**
   * A new repository at {@code <tmp>/lotus-parity/parity-demo}, made afresh: the same path every
   * run, since both apps show parts of it.
   */
  static Path repository() throws IOException, InterruptedException {
    var parent = Path.of(System.getProperty("java.io.tmpdir"), "lotus-parity");
    ParityTest.wipe(parent);
    var root = Files.createDirectories(parent).toRealPath().resolve("parity-demo");
    Files.createDirectories(root.resolve("src/demo"));
    Files.writeString(
        root.resolve(FILE),
        """
        package demo;

        /** Says hello. */
        class App {
          void run() {
            System.out.println("hello");
          }
        }
        """);
    Files.writeString(root.resolve("README.md"), "# Demo\n\nA folder for the parity test.\n");
    Files.writeString(root.resolve("Makefile"), "build:\n\t@echo built\n");
    git(root, "init", "-q", "-b", "main");
    git(root, "add", ".");
    git(root, "commit", "-q", "-m", "First commit");
    Files.writeString(
        root.resolve(FILE),
        """
        package demo;

        /** Says hello, then goodbye. */
        class App {
          void run() {
            System.out.println("hello");
            System.out.println("goodbye");
          }
        }
        """);
    Files.writeString(root.resolve("NOTES.md"), "new\n");
    return root;
  }

  private static void git(Path root, String... args) throws IOException, InterruptedException {
    var command =
        new ArrayList<>(
            List.of(
                "git",
                "-c",
                "user.name=Parity",
                "-c",
                "user.email=parity@example.com",
                "-c",
                "commit.gpgsign=false"));
    command.addAll(List.of(args));
    var p = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start();
    if (p.waitFor() != 0) {
      throw new IOException("git " + String.join(" ", args) + " failed in " + root);
    }
  }
}
