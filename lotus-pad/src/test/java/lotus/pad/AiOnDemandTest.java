package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.RateLimits;
import lotus.agent.Session;
import lotus.agent.codex.Codex;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionStore;
import lotus.pad.commands.Command;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad with no model connected (ADR 0106): a folder lands in the Editor, the editor works and
 * reaches no provider, each AI feature asks for a model where it is used, and once one is ready the
 * action asked for happens once.
 */
class AiOnDemandTest {

  /**
   * Counts the calls that reach a provider or start an agent; becomes ready when a key is saved or
   * Codex signs in.
   */
  static final class Spy implements AgentPort {
    final List<String> work = new CopyOnWriteArrayList<>();
    final List<String> requests = new CopyOnWriteArrayList<>();
    volatile boolean ready;

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      work.add("run");
      requests.add(request);
      emit.accept(new AgentEvent.Text("b1", "Done."));
      emit.accept(new AgentEvent.Finished("", false));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {
      work.add("answer");
    }

    @Override
    public boolean steer(Path root, String session, String id, String text) {
      work.add("steer");
      return false;
    }

    @Override
    public String summarize(Path root, String prompt) {
      work.add("summarize");
      return "LOUD";
    }

    @Override
    public List<Catalog.Entry> models(AgentSettings settings) {
      work.add("models");
      return List.of();
    }

    @Override
    public RateLimits readLimits(String backend) {
      work.add("readLimits");
      return RateLimits.NONE;
    }

    @Override
    public void configure(AgentSettings settings, AgentOptions options) {
      work.add("configure");
    }

    @Override
    public String signIn() {
      work.add("signIn");
      ready = true;
      return "console";
    }

    @Override
    public boolean canUseCodex() {
      return true;
    }

    @Override
    public String signInCodex() {
      work.add("signInCodex");
      ready = true;
      return Codex.DEFAULT;
    }

    @Override
    public String codexStatus() {
      work.add("codexStatus");
      return "";
    }

    @Override
    public String claudeCodeStatus() {
      work.add("claudeCodeStatus");
      return "";
    }

    @Override
    public String openCodeStatus() {
      work.add("openCodeStatus");
      return "";
    }

    @Override
    public void stop(String session) {}

    @Override
    public boolean ready() {
      return ready;
    }

    @Override
    public String model() {
      return ready ? "spy" : "";
    }

    @Override
    public String saveKey(String key) {
      ready = true;
      return "spy";
    }
  }

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("ai-on-demand").toAbsolutePath().normalize();
    Files.writeString(root.resolve("a.txt"), "first line\nsecond line\n");
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(root)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> launch(AgentPort agent) {
    return launch(agent, Prefs.DEFAULT);
  }

  private Headless<Pad.Model, Pad.Msg> launch(AgentPort agent, Prefs prefs) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            agent,
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE);
    return Headless.start(
            Lotuspad.program(
                root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static boolean asking(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().harness().dialog().filter(Connect.Open.class::isInstance).isPresent();
  }

  private static Connect.Open asked(Headless<Pad.Model, Pad.Msg> app) {
    return (Connect.Open) app.state().harness().dialog().orElseThrow();
  }

  /** A folder opened with no model lands in the Editor; with one, in the Agent view as before. */
  @Example
  void aFreshLaunchLandsInTheEditorWithNoModel() {
    var none = new Spy();
    var app = launch(none);
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.dump()).doesNotContain("Connect a model");
    assertThat(asking(app)).isFalse();

    var some = new Spy();
    some.ready = true;
    assertThat(launch(some).state().harness().view()).isEqualTo(Harness.View.AGENT);
  }

  /** Law: landing changes the view only when no model is ready, and then to the Editor. */
  @Property
  void landingMovesOnlyAnUnreadyHarnessToTheEditor(
      @ForAll boolean ready, @ForAll("views") Harness.View view) {
    var h = Harness.State.initial(ready, "m").view(view);
    var landed = Harness.landed(h);
    if (ready) {
      assertThat(landed).isSameAs(h);
    } else {
      assertThat(landed.view()).isEqualTo(Harness.View.EDITOR);
      assertThat(landed.sessions()).isEqualTo(h.sessions());
    }
  }

  @Provide
  Arbitrary<Harness.View> views() {
    return Arbitraries.of(Harness.View.class);
  }

  /**
   * Law: with no model, the editor's own work (typing, saving, Go to File, find, the Git panel, a
   * terminal, the palette's other commands) never asks for one and never reaches a provider.
   */
  @Example
  void theEditorWorksWithoutAModelAndCallsNoProvider() {
    var agent = new Spy();
    var app = launch(agent);
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.type("typed ").key("mod-s").settle();
    assertThat(Files.exists(root.resolve("a.txt"))).isTrue();
    app.key("mod-p").settle().type("a.t").key("escape").settle();
    app.key("mod-f").settle().type("line").key("escape").settle();
    app.send(new GitPanel.Show(true)).settle();
    app.key("mod-shift-p").settle().type("save").key("escape").settle();
    for (var id : List.of("file.save", "terminal.new", "file.go-to-file", "git.panel")) {
      app.send(new Palette.Pick(new Command.Id(id))).settle().key("escape").settle();
      assertThat(asking(app)).as(id).isFalse();
    }
    app.advance(Duration.ofSeconds(5)).settle();
    assertThat(asking(app)).isFalse();
    assertThat(app.dump()).doesNotContain("Connect a model");
    assertThat(app.state().toasts().shown()).isEmpty();
    assertThat(agent.work).isEmpty();
  }

  /** Law: prediction with no model asks nothing, says nothing and calls nothing. */
  @Example
  void predictionWithNoModelIsSilent() {
    var agent = new Spy();
    var app = launch(agent, Prefs.DEFAULT.predict(true));
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.type("third ").settle().advance(Duration.ofSeconds(3)).settle();
    assertThat(agent.work).isEmpty();
    assertThat(asking(app)).isFalse();
    assertThat(app.state().toasts().shown()).isEmpty();
    assertThat(app.state().code().predict()).isEmpty();
  }

  /** Showing the Agent view with no model shows the setup card there. */
  @Example
  void theAgentViewShowsTheSetupCard() {
    var app = launch(new Spy());
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(app.dump()).contains("Connect a model").contains("Use Claude Code");
  }

  /**
   * Law: sending from the composer with no model asks, keeps the draft, and sends it once when a
   * model is ready.
   */
  @Example
  void sendingAsksThenSendsTheDraftOnce() {
    var agent = new Spy();
    var app = launch(agent);
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.Draft("Say hi")).send(new Harness.Send()).settle();
    assertThat(asked(app).then()).contains(new Harness.Send("s1"));
    assertThat(app.state().harness().draft()).isEqualTo("Say hi");
    assertThat(agent.work).isEmpty();
    assertThat(app.dump()).contains("To send your message, connect a model.");

    app.send(new Harness.KeyDraft("sk-ant-1")).send(new Harness.SaveKey()).settle();
    assertThat(asking(app)).isFalse();
    assertThat(agent.requests).containsExactly("Say hi");
    app.advance(Duration.ofSeconds(5)).settle();
    assertThat(agent.requests).as("exactly once").hasSize(1);
  }

  /** Closing the setup forgets the action; a model connected later does nothing by itself. */
  @Example
  void notNowForgetsTheAction() {
    var agent = new Spy();
    var app = launch(agent);
    app.send(new Harness.Draft("Say hi")).send(new Harness.Send()).settle();
    assertThat(asking(app)).isTrue();
    app.press("Not now").settle();
    assertThat(asking(app)).isFalse();
    assertThat(app.state().harness().draft()).isEqualTo("Say hi");
    app.send(new Harness.KeySaved(Result.ok("spy"))).settle();
    assertThat(agent.requests).isEmpty();
  }

  /** Law: ⌘K with no model asks, then edits once a model is ready. */
  @Example
  void inlineEditAsksThenAsksTheModelOnce() {
    var agent = new Spy();
    var app = launch(agent);
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.send(new InlineEdit.Show())
        .send(new InlineEdit.Text("make it loud"))
        .send(new InlineEdit.Ask())
        .settle();
    assertThat(asked(app).then()).contains(new InlineEdit.Ask());
    assertThat(agent.work).isEmpty();
    assertThat(app.state().code().inline()).isPresent();

    app.press("Use Codex with ChatGPT").settle();
    assertThat(asking(app)).isFalse();
    assertThat(agent.work).containsExactly("signInCodex", "summarize");
  }

  /** Escape closes the setup wherever the focus is: in the ⌘K bar, which stays, or the composer. */
  @Example
  void escapeClosesTheSetupWhereverTheFocusIs() {
    var app = launch(new Spy());
    app.send(new Pad.Open(root.resolve("a.txt"))).settle();
    app.send(new InlineEdit.Show())
        .send(new InlineEdit.Text("make it loud"))
        .send(new InlineEdit.Ask())
        .settle();
    assertThat(asking(app)).isTrue();
    app.key("escape").settle();
    assertThat(asking(app)).isFalse();
    assertThat(app.state().code().inline()).isPresent();

    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.Draft("Say hi")).send(new Harness.Send()).settle();
    assertThat(asking(app)).isTrue();
    app.key("escape").settle();
    assertThat(asking(app)).isFalse();
    assertThat(app.state().harness().draft()).isEqualTo("Say hi");
  }

  /** While the setup is open over the Agent view, its choices are shown once, in the dialog. */
  @Example
  void theAgentViewShowsTheSetupOnceWhileTheDialogIsOpen() {
    var app = launch(new Spy());
    app.send(new Harness.ShowView(Harness.View.AGENT)).settle();
    app.send(new Harness.Draft("Say hi")).send(new Harness.Send()).settle();
    assertThat(asking(app)).isTrue();
    var dump = app.dump();
    assertThat(dump.split("Use Claude Code", -1)).hasSize(2);
  }

  /** Law: compacting with no model asks, then compacts once a model is ready. */
  @Example
  void compactingAsks() {
    var agent = new Spy();
    var app = launch(agent);
    app.send(new Harness.Compact()).settle();
    assertThat(asked(app).then()).contains(new Harness.Compact());
    app.send(new Harness.KeySaved(Result.ok("spy"))).settle();
    assertThat(asking(app)).isFalse();
  }

  /** A slash command that only changes the window works with no model. */
  @Example
  void localSlashCommandsNeedNoModel() {
    var app = launch(new Spy());
    app.send(new Harness.Draft("/new")).send(new Harness.Send()).settle();
    assertThat(asking(app)).isFalse();
    assertThat(app.state().harness().sessions()).hasSize(2);
  }

  /** The setup asked over another dialog gives that dialog back when it closes. */
  @Example
  void theSetupGivesBackTheDialogItCovered() {
    var app = launch(new Spy());
    app.send(new Settings.Show(Settings.Section.MODEL)).settle();
    var under = app.state().harness().dialog();
    assertThat(under).isPresent();
    app.send(new Harness.Compact()).settle();
    assertThat(asked(app).under()).isEqualTo(under);
    app.key("escape").settle();
    assertThat(app.state().harness().dialog()).isEqualTo(under);
  }
}
