package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitCli;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.BackgroundTasks;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.assertj.core.groups.Tuple;

/**
 * The Agent view's right panel is the one place for the session's changes, and a solid card whose
 * parts stay in their own boxes.
 */
class AgentPanelTest {

  static class Quiet implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {}

    @Override
    public Optional<String> stopBackground(Path folder, String session, String name) {
      return name.equals("dev-server")
          ? Optional.of(name + " is stopped (signal 9).")
          : Optional.empty();
    }

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return true;
    }

    @Override
    public String model() {
      return "scripted";
    }

    @Override
    public String saveKey(String key) {
      return "scripted";
    }
  }

  /**
   * A session that ran {@code commands} commands and changed {@code files} files, in a window of
   * {@code size}, in a git repository where those files are new: what the Changes list shows is
   * what git says.
   */
  private static Headless<Pad.Model, Pad.Msg> session(
      Theme theme, int commands, int files, Size size) throws IOException {
    var root = Files.createTempDirectory("panel").toRealPath();
    var git = GitCli.onPath();
    Assume.that(git.available());
    try {
      var init =
          new ProcessBuilder("git", "init", "-q").directory(root.toFile()).inheritIO().start();
      Assume.that(init.waitFor() == 0);
    } catch (InterruptedException e) {
      throw new IOException(e);
    }
    for (int i = 0; i < files; i++) {
      Files.createDirectories(root.resolve("src"));
      Files.writeString(root.resolve("src/Thing" + i + ".java"), "class Thing" + i + " {}\n");
    }
    try { // added, so git lists each file rather than the new folder
      var add = new ProcessBuilder("git", "add", "-A").directory(root.toFile()).inheritIO().start();
      Assume.that(add.waitFor() == 0);
    } catch (InterruptedException e) {
      throw new IOException(e);
    }
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new Quiet(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            git);
    var app =
        Headless.start(
                Lotuspad.program(root, theme, Optional.empty(), env, PadView.Chrome.PLAIN),
                size,
                TextMeasurer.monospace(),
                Platform.MAC)
            .settle();
    app.type("Work").key("enter").settle();
    for (int i = 0; i < files; i++) {
      var path = "src/Thing" + i + ".java";
      app.send(
          new Harness.Event(
              "s1", new AgentEvent.FileChanged(path, "", "class Thing" + i + " {}\n")));
    }
    for (int i = 0; i < commands; i++) {
      app.send(
          new Harness.Event(
              "s1",
              new AgentEvent.ToolCall("x" + i, "execute", "{\"command\":\"make " + i + "\"}", "")));
      app.send(
          new Harness.Event(
              "s1", new AgentEvent.ToolResult("x" + i, "ok", AgentEvent.Outcome.DONE)));
    }
    app.send(new Harness.Event("s1", new AgentEvent.Finished("", false)));
    return app.settle().idle();
  }

  private static final Pattern PART =
      Pattern.compile(
          "key=(top|grip|rule|changes) \\w+ \\[(-?[\\d.]+),(-?[\\d.]+)"
              + " ([\\d.]+)x([\\d.]+)\\]([^\\n]*)");

  /** Where the panel's parts are: top, bottom and the rest of the line. */
  private record Part(float top, float bottom, String style) {}

  private static Map<String, Part> parts(Headless<Pad.Model, Pad.Msg> app) {
    var out = new HashMap<String, Part>();
    var m = PART.matcher(app.dump());
    while (m.find()) {
      float y = Float.parseFloat(m.group(3));
      out.put(m.group(1), new Part(y, y + Float.parseFloat(m.group(5)), m.group(6)));
    }
    return out;
  }

  @Example
  void theSidebarKeepsProjectsAndTheRightPanelHoldsTheChanges() throws IOException {
    var app = session(Theme.light(), 1, 3, Size.of(1500, 900));
    var texts = app.dump();
    assertThat(texts).contains("text \"Projects\"").doesNotContain("text \"CHANGES\"");
    assertThat(texts)
        .doesNotContain("text \"src/Thing0.java\""); // no list anywhere while the panel is shut
    assertThat(app.dump()).contains("text \"3\""); // the shut panel's button counts the changes
    app.press("3").settle();
    assertThat(app.state().harness().layout().right()).isTrue();
    assertThat(app.dump())
        .contains("text \"Changes\"")
        .contains("text \"src/Thing0.java\"")
        .contains("text \"src/Thing2.java\"");
    assertThat(app.dump()).doesNotContain("text \"3\" ["); // open, the button no longer counts
  }

  @Example
  void aSessionWithoutChangesLeavesTheButtonPlain() throws IOException {
    var app = session(Theme.light(), 1, 0, Size.of(1500, 900));
    assertThat(
            app.dump()
                .lines()
                .filter(l -> l.contains("onPress=ToggleRight"))
                .findFirst()
                .orElseThrow())
        .contains("width=")
        .doesNotContain("padding=0,"); // an icon button: a square, not a chip
  }

  @Example
  void aRowOfTheRightPanelOpensTheReviewAtIt() throws IOException {
    var app = session(Theme.dark(), 0, 3, Size.of(1500, 900));
    app.send(new Harness.ToggleRight()).settle();
    app.press("src/Thing1.java").settle().idle();
    var review = (Review.Open) app.state().harness().dialog().orElseThrow();
    assertThat(review.git())
        .hasValueSatisfying(
            g -> assertThat(g.files()).extracting(FileChange::path).contains("src/Thing1.java"));
    assertThat(review.focus())
        .hasValueSatisfying(n -> assertThat(n.path()).isEqualTo("src/Thing1.java"));
  }

  /**
   * The list is git's: a file the agent never touched shows, and once committed the list is empty.
   */
  @Example
  void theListIsWhatGitSaysIsChanged() throws Exception {
    var app = session(Theme.light(), 0, 2, Size.of(1500, 900));
    app.send(new Harness.ToggleRight()).settle();
    assertThat(GitPanel.changed(app.state()))
        .extracting(GitPanel.Changed::path)
        .containsExactlyInAnyOrder("src/Thing0.java", "src/Thing1.java");
  }

  @Example
  void theChangesListScrollsInsideItsOwnSection() throws IOException {
    var app = session(Theme.light(), 0, 60, Size.of(1500, 900));
    app.send(new Harness.ToggleRight()).settle();
    var before = parts(app);
    float first = rowY(app, "src/Thing0.java");
    float x = 1400;
    float y = (before.get("changes").top() + before.get("changes").bottom()) / 2;
    app.scroll(x, y, 300).settle();
    assertThat(rowY(app, "src/Thing0.java")).isLessThan(first);
    assertThat(parts(app)).isEqualTo(before); // the sections themselves stay where they are
  }

  private static float rowY(Headless<Pad.Model, Pad.Msg> app, String path) {
    var m =
        Pattern.compile("text \"" + Pattern.quote(path) + "\" \\[[\\d.]+,(-?[\\d.]+) ")
            .matcher(app.dump());
    assertThat(m.find()).as(path).isTrue();
    return Float.parseFloat(m.group(1));
  }

  /**
   * However much the session ran and changed, the panel's top section, its divider and its Changes
   * section sit one under the other inside the panel, each scrolling (and so clipping) its own
   * content on the card's own colour, so nothing of one is drawn in another.
   */
  @Property(tries = 30)
  void thePartsOfThePanelNeverShareAPixel(
      @ForAll @IntRange(max = 40) int commands,
      @ForAll @IntRange(max = 60) int files,
      @ForAll @IntRange(min = 500, max = 1100) int height,
      @ForAll boolean dark)
      throws IOException {
    var app = session(dark ? Theme.dark() : Theme.light(), commands, files, Size.of(1400, height));
    app.send(new Harness.ToggleRight()).settle();
    var p = parts(app);
    var between = "grip"; // a short list fits its rows, yet its divider still drags
    assertThat(p).containsKeys("top", between, "changes");
    assertThat(p.get("top").bottom()).isLessThanOrEqualTo(p.get(between).top() + 0.01f);
    assertThat(p.get(between).bottom()).isLessThanOrEqualTo(p.get("changes").top() + 0.01f);
    assertThat(p.get("changes").bottom()).isLessThanOrEqualTo(height);
    assertThat(p.get("top").style()).contains("scrollY").contains("background=#FF");
    assertThat(p.get("changes").style()).contains("background=#FF");
  }

  @Example
  void aCommandRowOpensTheCommandAndAllItPrinted() throws IOException {
    var app = session(Theme.light(), 2, 1, Size.of(1500, 900));
    app.send(new Harness.ShowRight()).settle();
    app.press("make 1").settle();
    assertThat(app.state().harness().dialog()).get().isEqualTo(new Harness.CommandView("s1", "x1"));
    assertThat(app.dump())
        .contains("text \"Command\"")
        .contains("text \"Output, 1 line\"")
        .contains("text \"ok\"");
    app.key("escape").settle();
    assertThat(app.state().harness().dialog()).isEmpty();
    app.send(new Harness.OpenCommand("s1", "gone")).settle();
    assertThat(app.dump()).contains("This command is no longer in the session.");
  }

  @Example
  void theOverviewListsTheCommandsLeftRunning() throws IOException {
    var app = session(Theme.light(), 0, 1, Size.of(1500, 900));
    app.send(
        new Harness.Event(
            "s1",
            new AgentEvent.ToolCall(
                "b1",
                "start_background",
                "{\"command\":\"npm run dev\",\"name\":\"dev-server\"}",
                "")));
    app.send(
        new Harness.Event(
            "s1",
            new AgentEvent.ToolResult(
                "b1", "dev-server is running (pid 9).", AgentEvent.Outcome.DONE)));
    app.send(new Harness.ShowRight()).settle();
    assertThat(app.dump())
        .contains("text \"Background\"")
        .contains("text \"1 running\"")
        .contains("text \"dev-server\"")
        .contains("text \"npm run dev\"");
    app.press("dev-server").settle();
    assertThat(app.state().harness().dialog()).get().isEqualTo(new Harness.CommandView("s1", "b1"));
  }

  @Example
  void stopEndsACommandLeftRunningAndTheTranscriptSaysSo() throws IOException {
    var app = session(Theme.light(), 0, 1, Size.of(1500, 900));
    for (var name : List.of("dev-server", "watcher")) {
      app.send(
          new Harness.Event(
              "s1",
              new AgentEvent.ToolCall(
                  name,
                  "start_background",
                  "{\"command\":\"npm run " + name + "\",\"name\":\"" + name + "\"}",
                  "")));
      app.send(
          new Harness.Event(
              "s1",
              new AgentEvent.ToolResult(
                  name, name + " is running (pid 9).", AgentEvent.Outcome.DONE)));
    }
    app.send(new Harness.ShowRight()).settle();
    assertThat(app.dump()).contains("text \"2 running\"");
    app.press("Stop").settle(); // the newest row's: its own press, not the row's
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .contains("Could not stop watcher");
    app.send(new Harness.StopBackground("s1", "dev-server")).settle();
    assertThat(BackgroundTasks.of(app.state().harness().session().items()))
        .extracting(BackgroundTasks.Task::name, BackgroundTasks.Task::state)
        .containsExactly(
            Tuple.tuple("watcher", BackgroundTasks.State.RUNNING),
            Tuple.tuple("dev-server", BackgroundTasks.State.STOPPED));
    assertThat(app.dump()).contains("text \"1 running\"").contains("text \"Stopped\"");
  }
}
