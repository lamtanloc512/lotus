package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Tuple;

/**
 * Sessions for the Trajectory and Statistics tabs: arbitrary transcripts for the laws, a realistic
 * run for the views and the shots, a long one for the bench, and a program that shows one tab.
 */
final class TrajectoryFixtures {

  private TrajectoryFixtures() {}

  static final List<String> TOOLS =
      List.of(
          "execute", "read_file", "edit_file", "grep_files", "web_fetch", "general › read_file");

  static Arbitrary<Session.Tool> tools() {
    return Combinators.combine(
            Arbitraries.integers().between(1, 40),
            Arbitraries.of(TOOLS),
            Arbitraries.of(Session.ToolState.values()),
            Arbitraries.strings().alpha().ofMaxLength(6))
        .as((call, name, state, out) ->
            new Session.Tool("c" + call, name, "{\"command\":\"x" + call + "\"}", "", state, out));
  }

  /** An item that is not a sub-agent. */
  static Arbitrary<Session.Item> plain() {
    var text = Arbitraries.strings().alpha().ofMaxLength(5);
    return Arbitraries.oneOf(
        tools().map(t -> (Session.Item) t),
        tools().map(t -> (Session.Item) t),
        text.map(t -> (Session.Item) new Session.User(t)),
        text.map(t -> (Session.Item) new Session.Steer("s" + t, t, true)),
        text.map(t -> (Session.Item) new Session.Reply("b", t)),
        text.map(t -> (Session.Item) new Session.Reply("b", t)),
        text.map(t -> (Session.Item) new Session.Thought("t", t)),
        text.map(t -> (Session.Item) new Session.Notice(t, false)),
        text.map(t -> (Session.Item) new Session.Summary(t)),
        Arbitraries.just((Session.Item) new Session.Plan(List.of())),
        text.map(t -> (Session.Item) new Session.Checkpoint(t, "")));
  }

  /** Any item, a sub-agent holding a few items of its own among them. */
  static Arbitrary<Session.Item> items() {
    var agent =
        Combinators.combine(
                plain().list().ofMaxSize(4),
                Arbitraries.of(Session.AgentState.values()),
                Arbitraries.integers().between(0, 90))
            .as((inner, state, seconds) -> {
              var s = Session.start("sub", Session.Mode.AUTO);
              s = new Session(s.id(), "", inner, s.phase(), "", s.changes(), s.mode(), s.usage());
              return (Session.Item)
                  new Session.SubAgent("a1", "reviewer", "general", "check", "", state, seconds, s);
            });
    return Arbitraries.frequencyOf(Tuple.of(9, plain()), Tuple.of(1, agent));
  }

  static Arbitrary<List<Session.Item>> transcripts() {
    return items().list().ofMaxSize(40);
  }

  /** A session of {@code items}, idle or busy, with a last call's counts. */
  static Session session(List<Session.Item> items, boolean busy, int context, int cached) {
    var s = Session.start("s1", Session.Mode.AUTO);
    return new Session(
        s.id(),
        "t",
        items,
        busy ? Session.Phase.RUNNING : Session.Phase.IDLE,
        "",
        s.changes(),
        s.mode(),
        new Session.Usage(context, cached, 0, 200_000));
  }

  /** {@code s} after {@code events}. */
  static Session apply(Session s, AgentEvent... events) {
    for (var e : events) {
      s = Session.apply(s, e);
    }
    return s;
  }

  /**
   * A run as a user would have one: six turns of reading, editing and running tests, a command that
   * failed, a sub-agent that reviewed the change, and the last call's counts.
   */
  static Session realistic() {
    var s = Session.start("realistic", Session.Mode.AUTO);
    int call = 0;
    String[] requests = {
      "Add a placeholder engine that fills DOCX templates from JSON",
      "Read the paragraphs of a .docx and keep the runs' formatting",
      "Make find and replace work across runs",
      "Register the tools and rebuild the bundle",
      "continue",
      "Spawn one sub-agent to check it, and build again"
    };
    for (int turn = 0; turn < requests.length; turn++) {
      s = s.ask(requests[turn]);
      int steps = 2 + turn % 3 + (turn == 4 ? 6 : 0);
      for (int step = 0; step < steps; step++) {
        s =
            apply(
                s,
                new AgentEvent.Thinking(
                    "t" + turn + step, "Look at what the last command printed before going on."),
                new AgentEvent.Text(
                    "b" + turn + step,
                    step == 0
                        ? "I'll start by reading the engine and its tests."
                        : "The build is green so far; next I run the whole suite."));
        int calls = 1 + (turn + step) % 3;
        for (int c = 0; c < calls; c++) {
          call++;
          var id = "c" + call;
          String name;
          String input;
          String output;
          switch ((turn + step + c) % 5) {
            case 0 -> {
              name = "execute";
              input = "{\"command\":\"cd /work/vanban && npm test -- --run\"}";
              output = "Test Files  8 passed (8)\nTests  66 passed (66)";
            }
            case 1 -> {
              name = "read_file";
              input = "{\"path\":\"src/engine/TextEdit.ts\"}";
              output = "export function paragraph(doc: Doc, at: number) {\n".repeat(40);
            }
            case 2 -> {
              name = "edit_file";
              input = "{\"path\":\"src/engine/TextEdit.ts\",\"old\":\"run\",\"new\":\"runs\"}";
              output = "Edited src/engine/TextEdit.ts";
            }
            case 3 -> {
              name = "grep_files";
              input = "{\"pattern\":\"replaceAcrossRuns\"}";
              output = "src/engine/TextEdit.ts:42: export function replaceAcrossRuns(";
            }
            default -> {
              name = "execute";
              input = "{\"command\":\"npm run build:bundle\"}";
              output = "gen-tool-catalog: wrote docs/tool-catalog.md. exit=0";
            }
          }
          boolean fails = turn == 2 && step == 1 && c == 0;
          s =
              apply(
                  s,
                  new AgentEvent.ToolCall(id, name, input, ""),
                  new AgentEvent.ToolResult(
                      id,
                      fails ? "error TS2345: Argument of type 'Run' is not assignable" : output,
                      fails ? AgentEvent.Outcome.FAILED : AgentEvent.Outcome.DONE));
        }
      }
      if (turn == requests.length - 1) {
        s =
            apply(
                s,
                new AgentEvent.SubAgent(
                    "rev",
                    "vanban-reviewer",
                    "general",
                    "Review and rebuild vanban edit",
                    "",
                    Session.AgentState.RUNNING,
                    ""),
                new AgentEvent.Within("rev", new AgentEvent.Text("r1", "Reading the engine.")),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolCall("r2", "read_file", "{\"path\":\"src/engine.ts\"}", "")),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolResult(
                        "r2", "export const engine = 1", AgentEvent.Outcome.DONE)),
                new AgentEvent.Within(
                    "rev",
                    new AgentEvent.ToolCall("r3", "execute", "{\"command\":\"npm test\"}", "")),
                new AgentEvent.Within(
                    "rev", new AgentEvent.ToolResult("r3", "66 passed", AgentEvent.Outcome.DONE)),
                new AgentEvent.Within(
                    "rev", new AgentEvent.Text("r4", "Both checks pass; nothing to change.")));
        for (int tick = 0; tick < 25; tick++) {
          s = s.tick();
        }
        s =
            apply(
                s,
                AgentEvent.SubAgent.state("rev", Session.AgentState.DONE),
                new AgentEvent.Text(
                    "end",
                    "A sub-agent (vanban-reviewer) reviewed the engine and rebuilt it; all 66 tests"
                        + " pass."));
      }
      s =
          apply(
              s,
              new AgentEvent.Usage(209_400 + turn * 900, 200_000 + turn * 500, 3_200, 400_000),
              new AgentEvent.Finished("", false));
    }
    return s;
  }

  /** A session of {@code steps} steps over a few turns, each step a reply and one command. */
  static Session longRun(int steps) {
    var items = new ArrayList<Session.Item>(steps * 2 + 16);
    for (int i = 0; i < steps; i++) {
      if (i % 500 == 0) {
        items.add(new Session.User("Request " + (i / 500 + 1) + ": keep going"));
      }
      items.add(new Session.Reply("b" + i, "Step " + i + ": running the next check."));
      items.add(
          new Session.Tool(
              "c" + i,
              i % 3 == 0 ? "read_file" : "execute",
              "{\"command\":\"mvn -q test -Dtest=Case" + i + "\"}",
              "",
              i % 97 == 0 ? Session.ToolState.FAILED : Session.ToolState.DONE,
              "Tests run: " + i + ", Failures: 0"));
    }
    return session(items, false, 150_000, 140_000);
  }

  /** Which tab the program shows. */
  enum Tab {
    TRAJECTORY,
    STATISTICS,
    /** Neither: an empty page, the baseline a bench measures a tab against. */
    NONE,
    /** The conversation, as the Agent view draws it: what a tab's cost compares with. */
    CHAT
  }

  /** {@code s} under the id {@code id}. */
  static Session withId(Session s, String id) {
    return new Session(
        id,
        s.title(),
        s.items(),
        s.phase(),
        s.reply(),
        s.changes(),
        s.mode(),
        s.usage(),
        s.backend());
  }

  /**
   * Lotuspad on a temporary folder showing tab {@code tab} of {@code session} in place of the
   * window, at 1920 by 1080: the tab row's place, until it is merged.
   */
  static Headless<Pad.Model, Pad.Msg> launch(
      Session session, Tab tab, Theme theme, TextMeasurer text) throws IOException {
    return launch(session, tab, theme, text, Optional.empty());
  }

  /** As {@link #launch}, the newest turn having taken {@code took} seconds when known. */
  static Headless<Pad.Model, Pad.Msg> launch(
      Session session, Tab tab, Theme theme, TextMeasurer text, Optional<Integer> took)
      throws IOException {
    return launch(session, () -> tab, theme, text, took);
  }

  /** As {@link #launch}, drawing whichever tab {@code tab} names at each frame. */
  static Headless<Pad.Model, Pad.Msg> launch(
      Session session, Supplier<Tab> tab, Theme theme, TextMeasurer text, Optional<Integer> took)
      throws IOException {
    var root = Files.createTempDirectory("trajectory-view");
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new SteeringTest.Steerable(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(Files.createTempDirectory("trajectory-sessions"), 0, () -> 0L));
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var start = base.init();
    var h = start.harness();
    var id = h.session().id();
    var put = h.put(withId(session, id));
    if (took.isPresent()) {
      put = put.layout(put.layout().chat(put.layout().chat().took(id, took.get())));
    }
    var shown = start.harness(put);
    Function<Pad.Model, Node<Pad.Msg>> draw =
        m -> {
          Kit<Pad.Msg> k = new Kit<>(Ui.of(), theme);
          var page =
              switch (tab.get()) {
                case TRAJECTORY -> TrajectoryView.view(m, k);
                case STATISTICS -> StatisticsView.view(m, k);
                case NONE -> k.ui().column();
                case CHAT -> HarnessView.main(m, k);
              };
          return k.ui().column(page).grow(1).background(theme.background());
        };
    var program = new Program<>(shown, base.initCmd(), (m, ui) -> draw.apply(m), base.update());
    return Headless.start(program, Size.of(1920, 1080), text, Platform.MAC, true).settle();
  }

  /** The item a Trajectory row last asked the conversation to show. */
  static Optional<Inspect.Opened> opened(Pad.Model m) {
    return Inspect.of(m).opened();
  }
}
