package lotus.parity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.AgentEvent;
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

  /** A file holding a merge conflict, so the editor shows its sides and buttons. */
  static final String CONFLICT = "src/demo/Merge.java";

  /** What the search scene types into the Search page's files to include and to exclude. */
  static final String INCLUDE = "src/**/*.java", EXCLUDE = "**/Main.java";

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

  /** How a session of {@link #CREW} stands once seeded. */
  enum Stands {
    /** Asked and answered, the turn over. */
    DONE,
    /** Waiting for the user to allow a command. */
    ASKING,
    /** Its agent at work. */
    RUNNING,
    /** At work when seeded, then its turn ends while another is shown: a reply not seen. */
    REPLIED,
    /** Nothing asked yet. */
    EMPTY
  }

  /**
   * A session seeded into both apps for the sidebar's scenes.
   *
   * @param title its title
   * @param stands how it stands
   * @param parent the title of the session that started it, or {@code ""}
   */
  record Crew(String title, Stands stands, String parent) {}

  /**
   * The sessions of the sidebar's scenes: one that started two others, one waiting and one running,
   * one whose reply was not seen, and one with nothing asked.
   */
  static final List<Crew> CREW =
      List.of(
          new Crew("Ship the feature", Stands.DONE, ""),
          new Crew("Review the diff", Stands.ASKING, "Ship the feature"),
          new Crew("Run the test suite", Stands.RUNNING, "Ship the feature"),
          new Crew("Fix broken links", Stands.REPLIED, ""),
          new Crew("Notes", Stands.EMPTY, ""));

  /** Session {@code id} as {@code c} is seeded, before a reply ends it. */
  static Session crew(String id, Crew c) {
    var s = Session.start(id, Session.Mode.ASK).titled(c.title());
    return switch (c.stands()) {
      case EMPTY -> s;
      case RUNNING, REPLIED -> s.ask(c.title());
      case DONE ->
          Session.apply(
              Session.apply(s.ask(c.title()), new AgentEvent.Text("b1", "Done.")),
              new AgentEvent.Finished("", false));
      case ASKING ->
          Session.apply(
              Session.apply(
                  s.ask(c.title()),
                  new AgentEvent.ToolCall("c1", "bash", "{\"command\":\"mvn test\"}", "mvn test")),
              new AgentEvent.Approval("r1", List.of("c1")));
    };
  }

  /** The events that end a {@link Stands#REPLIED} session's turn. */
  static final List<AgentEvent> REPLY =
      List.of(new AgentEvent.Text("b1", "All links fixed."), new AgentEvent.Finished("", false));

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
   * Session {@code id} while its orchestrator has handed a change to four sub-agents: Ada (done),
   * Bo (asking before it runs the tests), Cy (at work) and Dee (failed).
   */
  static Session orchestrated(String id) {
    var s = Session.start(id, Session.Mode.AUTO).ask("Move checkout to the new payments API");
    for (var e : orchestrating(id)) {
      s = Session.apply(s, e);
    }
    return s;
  }

  private static AgentEvent in(String agent, AgentEvent e) {
    return new AgentEvent.Within(agent, e);
  }

  private static AgentEvent.SubAgent agent(String id, String name, String role, String task) {
    return new AgentEvent.SubAgent(
        id, name, role, task, "claude-sonnet", Session.AgentState.RUNNING, "");
  }

  private static List<AgentEvent> orchestrating(String session) {
    return List.of(
        new AgentEvent.Thinking(
            "t1",
            "Four pieces that do not touch each other: the client, the checkout flow, the tests"
                + " and a review. Each can go to a helper while I keep the plan."),
        agent("a1", "Ada", "explorer", "Find every call to PaymentsClient v1"),
        agent(
            "a2",
            "Bo",
            "worker",
            "Port PaymentsClient to the v2 API\nKeep the old method names; map the new error codes"),
        agent("a3", "Cy", "tester", "Write tests for refunds and retries"),
        agent("a4", "Dee", "worker", "Update Checkout to the new client"),
        in("a1", new AgentEvent.ToolCall("x1", "grep", "{\"pattern\":\"PaymentsClient\"}", "")),
        in("a1", new AgentEvent.ToolResult("x1", "7 matches in 4 files", AgentEvent.Outcome.DONE)),
        in(
            "a1",
            new AgentEvent.Text("r1", "Seven calls in four files; Checkout holds five of them.")),
        AgentEvent.SubAgent.state("a1", Session.AgentState.DONE),
        in(
            "a2",
            new AgentEvent.Thinking(
                "b0",
                "v2 returns a Result body instead of throwing; the old names can wrap it so callers"
                    + " stay as they are.")),
        in(
            "a2",
            new AgentEvent.ToolCall(
                "b1", "read_file", "{\"path\":\"src/demo/App.java\"}", "src/demo/App.java")),
        in("a2", new AgentEvent.ToolResult("b1", "class App {}", AgentEvent.Outcome.DONE)),
        in(
            "a2",
            new AgentEvent.Text(
                "b2", "Ported `charge` and `refund`; mapping the v2 error codes now.")),
        in("a2", new AgentEvent.ToolCall("b3", "execute", "{\"command\":\"make test\"}", "")),
        in(
            "a3",
            new AgentEvent.Thinking(
                "c0", "Refunds can be partial; a retry must never refund twice.")),
        in("a4", new AgentEvent.ToolCall("d1", "execute", "{\"command\":\"make build\"}", "")),
        in(
            "a4",
            new AgentEvent.ToolResult(
                "d1", "App.java:42: cannot find symbol: charge(Cart)", AgentEvent.Outcome.FAILED)),
        new AgentEvent.SubAgent(
            "a4",
            "",
            "",
            "",
            "",
            Session.AgentState.FAILED,
            "Checkout needs the ported client first"),
        new AgentEvent.Usage(84_200, 60_000, 5_100, 200_000),
        new AgentEvent.Approval(session, List.of("b3")));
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
    Files.writeString(
        root.resolve(CONFLICT),
        """
        package demo;

        /** Greets in the words both branches chose. */
        class Merge {
        <<<<<<< HEAD
          String greeting = "hello";
        =======
          String greeting = "hi";
          String farewell = "bye";
        >>>>>>> feature
        }
        """);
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
