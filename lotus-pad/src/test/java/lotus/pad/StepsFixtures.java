package lotus.pad;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;

/** Agent sessions told by their events, for tests and pictures of the transcript. */
final class StepsFixtures {

  private StepsFixtures() {}

  /**
   * Lotuspad with its shown session working on {@code request} for {@code seconds} by the clock.
   */
  static Headless<Pad.Model, Pad.Msg> start(
      Theme theme, TextMeasurer text, Size size, Path root, String request, int seconds) {
    return start(theme, text, size, root, s -> s.ask(request), seconds);
  }

  /**
   * Lotuspad with its shown session as {@code told} makes it from an empty one, working for {@code
   * seconds}.
   */
  static Headless<Pad.Model, Pad.Msg> start(
      Theme theme,
      TextMeasurer text,
      Size size,
      Path root,
      UnaryOperator<Session> told,
      int seconds) {
    var env = new Pad.Env(() -> {}, Optional::empty, p -> {}, new WorkingStatusTest.IdleAgent());
    var base = Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN);
    var init = base.init();
    var h = init.harness();
    var s = told.apply(h.session());
    var running = init.harness(h.put(s).layout(h.layout().elapsed(s.id(), Optional.of(seconds))));
    var program =
        new Program<>(
            running,
            Cmd.batch(
                base.initCmd(), Cmd.after(Harness.SECOND, new Harness.Second(s.id(), seconds + 1))),
            base.view(),
            base.update());
    return Headless.start(program, size, text, Platform.MAC, true).settle();
  }

  static String id(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().session().id();
  }

  static void emit(Headless<Pad.Model, Pad.Msg> app, AgentEvent... events) {
    for (var event : events) {
      app.send(new Harness.Event(id(app), event));
    }
    app.settle();
  }

  /** A finished call: its start and its result. */
  static AgentEvent[] call(
      String id,
      String name,
      String input,
      String path,
      String output,
      AgentEvent.Outcome outcome) {
    return new AgentEvent[] {
      new AgentEvent.ToolCall(id, name, input, path), new AgentEvent.ToolResult(id, output, outcome)
    };
  }

  static void run(Headless<Pad.Model, Pad.Msg> app, String id, String command, String output) {
    emit(
        app,
        call(
            id,
            "execute",
            "{\"command\":\"" + command + "\"}",
            "",
            output,
            AgentEvent.Outcome.DONE));
  }

  static void read(Headless<Pad.Model, Pad.Msg> app, String id, String path) {
    emit(
        app,
        call(
            id,
            "read_file",
            "{\"path\":\"" + path + "\"}",
            path,
            "# " + path + "\n",
            AgentEvent.Outcome.DONE));
  }

  static void edit(
      Headless<Pad.Model, Pad.Msg> app, String id, String path, String from, String to) {
    emit(
        app,
        new AgentEvent.ToolCall(
            id,
            "edit_file",
            "{\"path\":\""
                + path
                + "\",\"old_string\":\""
                + from
                + "\",\"new_string\":\""
                + to
                + "\"}",
            path),
        new AgentEvent.FileChanged(path, from + "\n", to + "\n"),
        new AgentEvent.ToolResult(id, "ok", AgentEvent.Outcome.DONE));
  }

  static void say(Headless<Pad.Model, Pad.Msg> app, String block, String text) {
    emit(app, new AgentEvent.Text(block, text));
  }

  /**
   * A turn that reads like Claude's app: replies between runs of steps, one of which has a failed
   * call.
   */
  static void readme(Headless<Pad.Model, Pad.Msg> app) {
    emit(
        app,
        new AgentEvent.Thinking(
            "t0", "The README is the front door; look at what is there first."));
    run(app, "c1", "ls -la", "README.md\nLICENSE.txt\ndocs\nlotus-pad");
    run(app, "c2", "git log --oneline -8", "9ddbe46 Merge main\n5016588 Merge click-refs");
    run(app, "c3", "find docs -name '*.png'", "docs/images/lotuspad.png\ndocs/images/counter.png");
    run(app, "c4", "wc -l README.md", "211 README.md");
    read(app, "c5", "README.md");
    say(
        app,
        "b1",
        "I am surveying the repo: the README, screenshots, licence, modules. The README is long but"
            + " reads like a design note, not a welcome.");
    run(app, "c6", "ls docs/images", "lotuspad.png");
    run(app, "c7", "mvn -q -v", "Apache Maven 3.9");
    run(app, "c8", "git status --short", "");
    say(
        app,
        "b2",
        "One thing only you can decide: the repo has no LICENSE file. I will leave a placeholder"
            + " badge until you choose one.");
    emit(
        app,
        call("c9", "grep_files", "{\"pattern\":\"TODO\"}", "", "none", AgentEvent.Outcome.DONE));
    emit(
        app,
        call(
            "c10",
            "grep_files",
            "{\"pattern\":\"Lotuspad\"}",
            "",
            "README.md:3",
            AgentEvent.Outcome.DONE));
    read(app, "c11", "docs/research/agent-chat.md");
    read(app, "c12", "CLAUDE.md");
    edit(app, "c13", "README.md", "# lotus-ui", "# Lotus");
    edit(app, "c14", "docs/overview.md", "old", "new");
    emit(
        app,
        call(
            "c15",
            "execute",
            "{\"command\":\"mvn -q verify\"}",
            "",
            "[ERROR] Tests run: 3, Failures: 1\n[ERROR] README link check failed",
            AgentEvent.Outcome.FAILED));
    say(
        app,
        "b3",
        "The README now opens with what Lotus is, a screenshot and a build line:\n\n"
            + "- **Why** it exists\n"
            + "- **Quick start** in three commands\n"
            + "- **Modules** at a glance\n\n"
            + "The link check failed on one anchor, which I will fix next.");
    emit(app, new AgentEvent.Finished("", false));
  }

  /** A turn in progress: an earlier run done, then the agent writes a file. */
  static void writing(Headless<Pad.Model, Pad.Msg> app) {
    run(app, "w1", "ls lotus-examples/src/main/java", "Gallery.java");
    read(app, "w2", "lotus-examples/src/main/java/lotus/examples/Gallery.java");
    say(
        app,
        "wb1",
        "The gallery renders each example to a PNG. I will add one that shows the transcript.");
    run(app, "w3", "git log --oneline -3", "9ddbe46 Merge main");
    read(app, "w4", "lotus-pad/src/main/java/lotus/pad/HarnessView.java");
    emit(
        app,
        new AgentEvent.ToolCall(
            "w5",
            "write_file",
            "{\"path\":\"Showcase.java\",\"content\":\"class Showcase {}\\n\"}",
            "Showcase.java"));
  }

  static List<String> lines(Headless<Pad.Model, Pad.Msg> app, String start) {
    return app.dump().lines().filter(l -> l.startsWith(start)).toList();
  }
}
