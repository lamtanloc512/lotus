package lotus.studio.boot;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.ui.agent.FilePreviewView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What a step costs in Lotus Studio against the size of what is open: the time and the bytes
 * allocated per step (a message and the frame it causes) for a streamed word in sessions of growing
 * length, and for a caret move and a typed character in files of growing length. The law it checks
 * by eye: the cost stays flat as the size grows. Not a test: skipped unless {@code -Dbench=true}.
 *
 * <pre>
 * mvn -pl lotus-studio test -Dtest=StudioBench -Dbench=true
 * </pre>
 */
@QuarkusTest
class StudioBench {

  private static final com.sun.management.ThreadMXBean TMX =
      (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

  private static final int WARM = 50;
  private static final int STEPS = 300;

  @Inject Instance<Program<Studio, Message>> programs;
  @Inject FakeLanguages servers;
  @Inject Inbox inbox;

  private Path root;

  @BeforeEach
  void folder() throws IOException {
    assumeTrue(Boolean.getBoolean("bench"), "a bench: -Dbench=true");
    root = Files.createTempDirectory("studio-bench").toRealPath();
  }

  @AfterEach
  void clean() throws IOException {
    if (root != null && Files.exists(root)) {
      try (var walk = Files.walk(root)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Test
  void streamedWords() {
    for (int turns : new int[] {20, 100, 400}) {
      var app = agent(session(turns));
      var id = app.state().agent().session().id();
      report(
          "stream word, " + turns + " turns",
          app,
          i -> app.send(new AgentMessage.Event(id, new AgentEvent.Text("live", "word" + i + " "))));
    }
  }

  /**
   * A streamed word in a long session with a 5000-line file the session changed: the right-hand
   * panel shut, on its Overview, then that file shown beside the chat as its text and as its diff,
   * the Overview again and the file again, so warming up favours no case (ADR 0140).
   */
  @Test
  void streamedWordsBesideAFile() throws IOException {
    var text = javaFile(5000);
    Files.writeString(root.resolve("Big.java"), text);
    for (int turns : new int[] {100, 400}) {
      var s = session(turns);
      s = Session.apply(s, new AgentEvent.FileChanged("Big.java", javaFile(4000), text));
      var app = agent(s.ask("One more"));
      var id = app.state().agent().session().id();
      Consumer<Integer> word =
          i -> app.send(new AgentMessage.Event(id, new AgentEvent.Text("live", "word" + i + " ")));
      report("stream, shut, " + turns, app, word);
      app.send(new WindowMessage.ToggleRight()).settle();
      report("stream, overview, " + turns, app, word);
      app.send(new FilePreviewMessage.Open("Big.java", FilePreview.Mode.FILE)).settle();
      int built = FilePreviewView.built;
      report("stream, file 5000, " + turns, app, word);
      app.send(new FilePreviewMessage.Mode("Big.java", FilePreview.Mode.DIFF)).settle();
      report("stream, diff 5000, " + turns, app, word);
      int rebuilt = FilePreviewView.built - built - 1;
      app.send(new FilePreviewMessage.CloseShown()).settle();
      report("stream, overview again, " + turns, app, word);
      app.send(new FilePreviewMessage.Open("Big.java", FilePreview.Mode.FILE)).settle();
      report("stream, file again, " + turns, app, word);
      app.send(new FilePreviewMessage.Mode("Big.java", FilePreview.Mode.DIFF)).settle();
      report("stream, diff again, " + turns, app, word);
      System.out.printf("BENCH panels built while streaming: %d%n", rebuilt);
    }
  }

  /**
   * A streamed word with the right-hand panel shut, in a session without a file change and in the
   * same session with one 5000-line change, interleaved and run twice after a warm-up of both, so
   * the two can be compared: the law is that the change costs nothing while it is not shown. With
   * {@code -Dbench.jfr=prefix} the first measured round of each is recorded to {@code prefix-0.jfr}
   * and {@code prefix-1.jfr}.
   */
  @Test
  void streamedWordsWithABigChange() throws Exception {
    var plain = session(100).ask("One more");
    var change = new AgentEvent.FileChanged("Big.java", javaFile(4000), javaFile(5000));
    var changed = Session.apply(session(100), change).ask("One more");
    var apps = List.of(agent(plain), agent(changed));
    var names = List.of("shut, no change", "shut, 5000-line change");
    var jfr = System.getProperty("bench.jfr");
    for (int round = 0; round < 3; round++) {
      for (int k = 0; k < apps.size(); k++) {
        var app = apps.get(k);
        var id = app.state().agent().session().id();
        Consumer<Integer> word =
            i ->
                app.send(new AgentMessage.Event(id, new AgentEvent.Text("live", "word" + i + " ")));
        if (round == 0) {
          report(null, app, word);
        } else if (round == 1 && jfr != null) {
          try (var recording =
              new jdk.jfr.Recording(jdk.jfr.Configuration.getConfiguration("profile"))) {
            recording.start();
            report(names.get(k) + " #" + round, app, word);
            recording.stop();
            recording.dump(Path.of(jfr + "-" + k + ".jfr"));
          }
        } else {
          report(names.get(k) + " #" + round, app, word);
        }
      }
    }
  }

  @Test
  void editorSteps() throws IOException {
    for (int lines : new int[] {300, 3000, 20000}) {
      var file = root.resolve("Big" + lines + ".java");
      Files.writeString(file, javaFile(lines));
      var app = start().send(new FilesMessage.Select(file)).settle();
      app.click(900, 400).settle();
      report("caret down, " + lines + " lines", app, i -> app.key(i % 2 == 0 ? "down" : "up"));
      report("type, " + lines + " lines", app, i -> app.type(i % 2 == 0 ? "x" : " "));
      report("hover, " + lines + " lines", app, i -> app.hover(600 + i % 200, 300 + i % 150));
    }
  }

  /**
   * The editor of a 3,000-line Java file whose server gave 2,000 inlay hints and 1,500 classed
   * names (ADR 0139), with the decorations on and then off, so the two can be compared.
   */
  @Test
  void decoratedEditorSteps() throws Exception {
    int lines = 3000;
    var file = root.resolve("Decor.java");
    Files.writeString(file, javaFile(lines));
    var hints = new ArrayList<Lsp.Hint>();
    var tokens = new ArrayList<Lsp.Token>();
    for (int i = 0; i < lines; i++) {
      int line = i + 3;
      int open = ("  int field" + i + " = compute(").length();
      if (hints.size() < 2000) {
        hints.add(new Lsp.Hint(new Lsp.Pos(line, open), "a:", Lsp.HintKind.PARAMETER, false, true));
      }
      if (i % 2 == 0) {
        tokens.add(new Lsp.Token(line, 6, ("field" + i).length(), "property", List.of()));
        tokens.add(new Lsp.Token(line, open - 8, 7, "method", List.of()));
      }
    }
    servers.reset();
    servers.decor(hints, tokens);
    for (boolean on : new boolean[] {false, true, false, true}) {
      var app = start();
      servers.report(Lsp.Status.ready("java", "JDT LS"));
      var deadline = System.nanoTime() + 10_000_000_000L;
      while (!app.state().lsp().status().containsKey("java") && System.nanoTime() < deadline) {
        inbox.drain().forEach(app::send);
        app.settle();
        Thread.sleep(10);
      }
      app.send(new SettingsMessage.Set("inlay_hints.enabled", String.valueOf(on)))
          .send(new SettingsMessage.Set("semantic_tokens.enabled", String.valueOf(on)))
          .send(new FilesMessage.Select(file))
          .settle()
          .advance(Decorations.REST)
          .settle();
      var e = app.state().lsp().decorations().of(file);
      if (on && (e.isEmpty() || e.get().hints().size() < 2000)) {
        throw new IllegalStateException("no decorations: " + e);
      }
      app.click(900, 400).settle();
      var mode = on ? "decor on" : "decor off";
      report("caret down, " + mode, app, i -> app.key(i % 2 == 0 ? "down" : "up"));
      report("type, " + mode, app, i -> app.type(i % 2 == 0 ? "x" : " "));
      report("hover, " + mode, app, i -> app.hover(600 + i % 200, 300 + i % 150));
    }
    servers.reset();
  }

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1920, 1080), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(root))
        .settle();
  }

  private Headless<Studio, Message> agent(Session s) {
    var app = start().send(new WindowMessage.ShowAgent()).settle();
    var id = app.state().agent().session().id();
    var saved = new SavedSession(TrajectoryFixtures.withId(s, id), root.toString(), 0);
    return app.send(new AgentMessage.Loaded(Optional.of(root), id, Result.ok(saved))).settle();
  }

  private static Session session(int turns) {
    var s = Session.start("bench", Session.Mode.ASK);
    for (int t = 0; t < turns; t++) {
      s = s.ask("Question " + t + ": rename the field and update its callers.");
      var text = new StringBuilder();
      for (int l = 0; l < 12; l++) {
        text.append("Line ").append(l).append(" of answer ").append(t).append(", with `code`.\n\n");
      }
      s = Session.apply(s, new AgentEvent.Text("b" + t, text.toString()));
      s = Session.apply(s, new AgentEvent.ToolCall("c" + t, "read_file", "{}", "src/A.java"));
      s = Session.apply(s, new AgentEvent.ToolResult("c" + t, "ok", AgentEvent.Outcome.DONE));
      s = Session.apply(s, new AgentEvent.Finished("", false));
    }
    return s.ask("Last question");
  }

  private static String javaFile(int lines) {
    var out = new StringBuilder("package bench;\n\nclass Big {\n");
    for (int i = 0; i < lines; i++) {
      out.append("  int field").append(i).append(" = compute(").append(i).append(", \"s\");\n");
    }
    return out.append("}\n").toString();
  }

  private static void report(String name, Headless<Studio, Message> app, Consumer<Integer> step) {
    for (int i = 0; i < WARM; i++) {
      step.accept(i);
      app.settle();
    }
    var ns = new long[STEPS];
    long bytes = 0;
    long thread = Thread.currentThread().threadId();
    for (int i = 0; i < STEPS; i++) {
      long a = TMX.getThreadAllocatedBytes(thread);
      long t = System.nanoTime();
      step.accept(WARM + i);
      app.settle();
      ns[i] = System.nanoTime() - t;
      bytes += TMX.getThreadAllocatedBytes(thread) - a;
    }
    java.util.Arrays.sort(ns);
    if (name == null) {
      return;
    }
    System.out.printf(
        "BENCH %-28s median %7.3f ms  p95 %7.3f ms  %8.1f KB/step%n",
        name, ns[STEPS / 2] / 1e6, ns[STEPS * 95 / 100] / 1e6, bytes / 1024.0 / STEPS);
  }
}
