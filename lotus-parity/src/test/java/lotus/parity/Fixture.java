package lotus.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.Session;

/**
 * The folder both apps open: a small Java project in a git repository with one commit, then a
 * changed file and a new one, so the Git page, the folder panel's tints and the gutter have
 * something to show. Its name is fixed, so both windows show the same title.
 */
final class Fixture {

  /** The file open in both apps. */
  static final String FILE = "src/demo/App.java";

  /** A file with an entry point and a test, so the editor's gutter has run buttons. */
  static final String RUNNABLE = "src/demo/Main.java";

  /** What the terminal scene runs: the same lines in both apps. */
  static final String TASK = "printf 'Compiling 3 files\\n\\033[32mBUILD SUCCESS\\033[0m\\n'";

  private Fixture() {}

  /**
   * A finished turn of session {@code id}, as both apps read it back from disk: a request, the
   * model's thinking, a read and a command, and the answer, with the context it used.
   */
  static Session session(String id) {
    var items =
        List.<Session.Item>of(
            new Session.User("Why does the build fail on a clean checkout?"),
            new Session.Thought(
                "b1",
                "The build target only echoes a line. I should read the app, then run the build"
                    + " to see what it prints."),
            new Session.Tool(
                "c1",
                "read_file",
                "{\"path\":\"src/demo/App.java\"}",
                "src/demo/App.java",
                Session.ToolState.DONE,
                "package demo;\n\n/** Says hello, then goodbye. */\nclass App {}\n"),
            new Session.Tool(
                "c2",
                "execute",
                "{\"command\":\"make build\",\"description\":\"Run the build\"}",
                "",
                Session.ToolState.DONE,
                "built\n"),
            new Session.Reply(
                "r1",
                "The build does not fail: `make build` prints **built** and exits with 0.\n\n"
                    + "The change to the app only adds a second line of output, so nothing"
                    + " else needs to change."));
    return new Session(
        id,
        "Build check",
        items,
        Session.Phase.IDLE,
        "",
        Map.of(),
        Session.Mode.ASK,
        new Session.Usage(12_400, 9_800, 420, 200_000),
        Session.Backend.NONE);
  }

  /**
   * A new repository named {@code parity-demo} in a folder of its own under {@code <tmp>}: a run's
   * own, so two runs at once (two worktrees, two looks) never make, change or delete each other's
   * repository while either app reads it. Both apps of one run open the same path.
   */
  static Path repository() throws IOException, InterruptedException {
    var parent = Files.createTempDirectory("lotus-parity-");
    var root = parent.toRealPath().resolve("parity-demo");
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
    Files.writeString(
        root.resolve(RUNNABLE),
        """
        package demo;

        /** Starts the demo. */
        class Main {
          public static void main(String[] args) {
            new App().run();
          }

          @Test
          void runs() {
            new App().run();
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
