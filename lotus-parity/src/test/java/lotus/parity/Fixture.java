package lotus.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.Session;
import lotus.agent.Todo;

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

  /** When both apps' clocks stand (milliseconds since 1970). */
  static final long NOW = 1_764_759_071_000L;

  /**
   * A session kept on disk before the Agent view opens, with how long before {@link #NOW} it was
   * written.
   *
   * @param id its id, which names its file in both apps
   * @param request what was asked in it, which is its title
   * @param ago how long before {@link #NOW} it was written, in milliseconds
   */
  record Kept(String id, String request, long ago) {}

  /** The sessions kept for the folder: one of each age's unit, and more than a project shows. */
  static final List<Kept> KEPT =
      List.of(
          new Kept("s21", "Fix the flaky test", 30_000L),
          new Kept("s22", "Rename the config keys", 5 * 60_000L),
          new Kept("s23", "Add a section to the README", 3 * 3_600_000L),
          new Kept("s24", "Upgrade the build plugin", 2 * 86_400_000L),
          new Kept("s25", "Why is the sidebar too narrow?", 15 * 86_400_000L),
          new Kept("s26", "Split the parser in two", 120 * 86_400_000L),
          new Kept("s27", "Draft the release notes", 800 * 86_400_000L),
          new Kept("s28", "Tidy the imports", 900 * 86_400_000L));

  /** Session {@code k} as its file keeps it: its request, answered, the turn over. */
  static Session kept(Kept k) {
    var items =
        List.<Session.Item>of(
            new Session.User(k.request()), new Session.Reply("r1", "Done: " + k.request()));
    return new Session(
        k.id(),
        k.request(),
        items,
        Session.Phase.IDLE,
        "",
        Map.of(),
        Session.Mode.ASK,
        Session.Usage.NONE,
        Session.Backend.NONE);
  }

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
   * The plan the session shown reports in the Timeline's scenes: four tasks done, one active and
   * two pending.
   */
  static final List<Todo> PLAN =
      List.of(
          new Todo("Map every call to the old payments client", Todo.State.DONE),
          new Todo("Port PaymentsClient to the v2 API", Todo.State.DONE),
          new Todo("Update Checkout to the new client", Todo.State.DONE),
          new Todo("Map the new error codes", Todo.State.DONE),
          new Todo("Cover refunds and retries with tests", Todo.State.ACTIVE),
          new Todo("Remove the old client", Todo.State.PENDING),
          new Todo("Review the change as a whole", Todo.State.PENDING));

  /** The task of {@link #STEPPED} whose steps fold. */
  static final String STEPPED_TASK = "Document text engine";

  /**
   * A task as both apps' Timelines take it: its key and title, state, note and steps. A session
   * records no steps or notes yet, so the Timeline with steps is compared alone.
   */
  record Task(String title, Todo.State state, String note, List<Task> steps) {}

  /** A plan whose first task has steps with notes, and whose others have none. */
  static final List<Task> STEPPED =
      List.of(
          new Task(
              STEPPED_TASK,
              Todo.State.ACTIVE,
              "",
              List.of(
                  new Task(
                      "Read paragraphs from a .docx",
                      Todo.State.DONE,
                      "readDocument with five specs; the engine's suite is green.",
                      List.of()),
                  new Task(
                      "Run-aware find and replace",
                      Todo.State.ACTIVE,
                      "Bold runs and spans across runs covered.",
                      List.of()),
                  new Task("Paragraph-scoped edit", Todo.State.PENDING, "", List.of()))),
          new Task(
              "Host tools read and edit", Todo.State.DONE, "Four tools registered.", List.of()),
          new Task("Panel that lists and previews documents", Todo.State.PENDING, "", List.of()));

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
