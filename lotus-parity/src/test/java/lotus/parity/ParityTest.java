package lotus.parity;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Point;
import lotus.core.Size;
import lotus.kit.Look;
import lotus.pad.Pad;
import lotus.pad.PadParity;
import lotus.pad.agent.SessionFiles;
import lotus.process.ProcessPort;
import lotus.process.Processes;
import lotus.render.RenderOptions;
import lotus.render.SkiaText;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Agent;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.SidebarMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.agent.SessionStore;
import org.junit.jupiter.api.Test;

/**
 * Lotus Studio against Lotuspad, pixel by pixel: both apps start on the same folder (a git
 * repository with a changed file), at the same window size, in the same look, with the same file
 * open, and are driven through the same scenes by the same keys. In each scene every {@link Region}
 * is found in each app's tree, cropped from each picture and compared ({@link Pixels}). A region
 * that differs fails unless {@code parity-allowlist.txt} lists it; a listed region that matches
 * fails too, so the list only shrinks. Every comparison is written under {@code
 * target/parity/<look>/}: the side-by-side and difference pictures, both windows and their trees,
 * and {@code report.md}.
 *
 * <p>A subclass names the look; its Quarkus profile tells Studio whether the system is dark.
 */
abstract class ParityTest {

  /**
   * The window both apps open in: 1200×800, or {@code -Dlotus.parity.window=WIDTHxHEIGHT} for
   * larger shots.
   */
  static final Size WINDOW = window(System.getProperty("lotus.parity.window", "1200x800"));

  private static Size window(String size) {
    var parts = size.split("x");
    return Size.of(Float.parseFloat(parts[0]), Float.parseFloat(parts[1]));
  }

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;

  /** {@code light} or {@code dark}. */
  abstract String look();

  /**
   * The scenes, each reached from the one before by the same steps in both apps.
   *
   * <p>{@link #SPLIT} compares how split panes are drawn, so it splits from the same neutral state
   * in both: ⌘↑ first puts the caret at line 1 with nothing selected. Studio keeps each editor's
   * caret and selection across a split, which Lotuspad does not; that is a deliberate behaviour,
   * covered by {@code StudioPanesTest.splittingKeepsTheFirstPanesEditorAndShowsTheFileBesideIt}.
   *
   * <p>{@link #AGENT_CHAT} reads the same finished turn ({@link Fixture#session}) back into both
   * apps and shows it beside the editor; {@link #AGENT_CHAT_OPEN} opens its group of steps and its
   * thinking, and {@link #AGENT_CHAT_FOLDED} closes the turn, folding its process away.
   *
   * <p>{@link #AGENT_SIDEBAR} keeps {@link Fixture#KEPT} on disk in each app's store, lists them
   * again in both and shows the Agent view, whose sidebar lists them under the project with their
   * ages; both apps' clocks stand at {@link Fixture#NOW}.
   *
   * <p>{@link #AGENT_VIEW} stays in that Agent view and compares its content: the conversation of
   * {@link Fixture#session} across the content card, its header, its column and its composer, with
   * the right-hand panel shut in both.
   *
   * <p>{@link #AGENT_TEAM} reads {@link Fixture#orchestrated} back as the session shown, whose
   * header then has the sub-agent switcher; {@link #AGENT_SWITCHER}, {@link #AGENT_ENVIRONMENT} and
   * {@link #AGENT_MORE} open the header's popovers by their buttons, {@link #AGENT_SUBAGENT} shows
   * Bo's own conversation, read-only, and {@link #AGENT_TRAJECTORY} and {@link #AGENT_STATISTICS}
   * its other tabs (ADR 0124).
   * <p>The sidebar's scenes of ADR 0124 follow: {@link #AGENT_SIDEBAR_NEEDS} seeds {@link
   * Fixture#CREW} into both apps, the shown session staying the same, so Needs you lists the one
   * that waits; {@link #AGENT_SIDEBAR_NESTED} compares the started sessions under their parent and
   * each row's mark; {@link #AGENT_SIDEBAR_SEARCH} types in the search, {@link
   * #AGENT_SIDEBAR_FILTER} opens the filter menu, {@link #AGENT_SIDEBAR_PINNED} pins a row and
   * {@link #AGENT_SIDEBAR_HOVER} opens a row's menu from its hover buttons.
   * <p>{@link #AGENT_PLAN_PILL} has the session shown report {@link Fixture#PLAN}, part done, so
   * the plan's pill stands over the composer; {@link #AGENT_TIMELINE} presses the pill, which opens
   * the right-hand panel on the Timeline (ADR 0124).
   */
  enum Scene {
    BASE,
    PROJECT_PICKER,
    BRANCH_PICKER,
    FIND,
    GO_TO_LINE,
    PALETTE,
    GO_TO_FILE,
    SETTINGS,
    TERMINAL,
    GIT,
    UNTITLED,
    SAVE_AS,
    RUN_BUTTONS,
    CONFLICTS,
    EXPAND_SELECTION,
    SEARCH_FILTERS,
    SPLIT,
    SETTINGS_APPEARANCE("APPEARANCE"),
    SETTINGS_KEYMAP("KEYMAP"),
    SETTINGS_EDITOR("EDITOR"),
    SETTINGS_SERVERS("SERVERS"),
    SETTINGS_SEARCH("SEARCH"),
    SETTINGS_WINDOW("WINDOW"),
    SETTINGS_PANELS("PANELS"),
    SETTINGS_TERMINAL("TERMINAL"),
    SETTINGS_GIT("GIT"),
    AGENT_CHAT,
    AGENT_CHAT_OPEN,
    AGENT_CHAT_FOLDED,
    AGENT_SIDEBAR,
    AGENT_VIEW,
    AGENT_TEAM,
    AGENT_SWITCHER,
    AGENT_SUBAGENT,
    AGENT_ENVIRONMENT,
    AGENT_MORE,
    AGENT_TRAJECTORY,
    AGENT_STATISTICS,
    AGENT_SIDEBAR_NEEDS,
    AGENT_SIDEBAR_NESTED,
    AGENT_SIDEBAR_SEARCH,
    AGENT_SIDEBAR_FILTER,
    AGENT_SIDEBAR_PINNED,
    AGENT_SIDEBAR_HOVER,
    AGENT_PLAN_PILL,
    AGENT_TIMELINE;

    /** The Settings section the scene shows, or {@code null} for a scene of another kind. */
    final String section;

    Scene() {
      this(null);
    }

    Scene(String section) {
      this.section = section;
    }
  }

  @Test
  void studioLooksLikeLotuspad() throws Exception {
    boolean dark = look().equals("dark");
    var out = Path.of("target", "parity", look());
    wipe(out);
    wipe(home.root());
    Files.createDirectories(out);
    var root = Fixture.repository();
    var theme = Look.modern(dark).theme();
    var options = new RenderOptions(theme.background(), theme.foreground(), theme.ring(), 2);
    var allow =
        Allowlist.parse(
            new String(
                Objects.requireNonNull(
                        ParityTest.class.getResourceAsStream("/parity-allowlist.txt"),
                        "parity-allowlist.txt")
                    .readAllBytes(),
                StandardCharsets.UTF_8));
    var verdicts = new ArrayList<Row>();
    try (var text = SkiaText.of(theme.fonts().sans());
        var processes = Processes.local()) {
      var pad = new PadDriver(root, dark, processes, text, options, home.keymap());
      var studio = new StudioDriver(root, text, options);
      for (var scene : Scene.values()) {
        pad.enter(scene);
        studio.enter(scene);
        var a = pad.shot();
        var b = studio.shot();
        var name = scene.name().toLowerCase(Locale.ROOT);
        Files.write(out.resolve("window-" + name + "-pad.png"), a.png());
        Files.write(out.resolve("window-" + name + "-studio.png"), b.png());
        Files.writeString(out.resolve("window-" + name + "-pad.txt"), a.dump());
        Files.writeString(out.resolve("window-" + name + "-studio.txt"), b.dump());
        for (var region : Region.in(scene)) {
          var v =
              Pixels.compare(
                  region.name(),
                  a.image(),
                  region.pad().find(a.root()),
                  b.image(),
                  region.studio().find(b.root()),
                  Shot.SCALE,
                  out);
          verdicts.add(new Row(region.name(), v, allow.reason(region.name(), look()).orElse(null)));
        }
        pad.leave(scene);
        studio.leave(scene);
      }
    } finally {
      wipe(root.getParent());
    }
    Files.writeString(out.resolve("report.md"), report(verdicts));
    var failures = new ArrayList<String>();
    for (var row : verdicts) {
      allow.judge(row.region(), look(), row.verdict()).ifPresent(failures::add);
    }
    assertThat(failures).as("regions out of parity").isEmpty();
  }

  record Row(String region, Pixels.Verdict verdict, String reason) {}

  private String report(List<Row> rows) {
    var md = new StringBuilder("| Region | " + look() + " | Detail | Allowed because |\n");
    md.append("|---|---|---|---|\n");
    for (var r : rows) {
      md.append("| ")
          .append(r.region())
          .append(" | ")
          .append(r.verdict().outcome().label())
          .append(" | ")
          .append(r.verdict().detail())
          .append(" | ")
          .append(r.reason() == null ? "" : r.reason())
          .append(" |\n");
    }
    return md.toString();
  }

  static void wipe(Path dir) throws IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /**
   * The parts of {@link Fixture#session} that open and close: its turn (item 0), its group of steps
   * (from call {@code c1}) and its thinking (item 1).
   */
  enum Fold {
    TURN,
    STEPS,
    THOUGHT
  }

  /** The keys and messages that move one app from scene to scene. */
  private abstract static class Driver {

    abstract Headless<?, ?> app();

    abstract void quiet();

    abstract void runTask(String title, String line);

    /** Opens {@code file} of the fixture in the editor. */
    abstract void open(String file);

    /** Shows the open Settings dialog's {@code section}. */
    abstract void settings(String section);

    /** Types {@code include} and {@code exclude} into the Search page's file filters. */
    abstract void filters(String include, String exclude);

    /** Reads {@link Fixture#session} back as the session shown, beside the editor. */
    abstract void chat();

    /** Turns {@code fold} of the session shown the other way. */
    abstract void flip(Fold fold);

    /** Keeps {@link Fixture#KEPT} on disk, lists them again and shows the Agent view. */
    abstract void sidebar();

    /** Reads {@link Fixture#orchestrated} back as the session shown. */
    abstract void team();

    /** Shows the session shown in its header's tab {@code tab} (a {@code Tab} name). */
    abstract void tab(String tab);

    /** Shows sub-agent {@code agent} of the session shown, read-only. */
    abstract void subAgent(String agent);

    /** Shows the session shown's own conversation again. */
    abstract void root();
    /**
     * Seeds {@link Fixture#CREW}: each session opened as it stands, the started ones said to be
     * their parent's, the session shown before shown again, then the replied one's turn ended.
     */
    abstract void crew();

    /** Pins the session titled {@code title}, or unpins it. */
    abstract void pin(String title, boolean on);

    /** Opens the sidebar's search, or closes it. */
    abstract void search(boolean open);

    /** Has the session shown report {@link Fixture#PLAN}. */
    abstract void plan();

    final SkiaText text;
    final RenderOptions options;

    Driver(SkiaText text, RenderOptions options) {
      this.text = text;
      this.options = options;
    }

    Shot shot() {
      quiet();
      return Shot.of(app(), text, options);
    }

    /** Clicks the middle of the first box keyed {@code key}, as a user would. */
    void clickKey(String key) {
      quiet();
      var at = Finder.key(key).find(app().measured().root()).orElseThrow().center();
      app().click(at.x(), at.y());
      quiet();
    }

    /** Clicks the middle of the first box whose tooltip is {@code tip}, as a user would. */
    void clickTip(String tip) {
      quiet();
      var at =
          Finder.first(
                  app().measured().root(),
                  b ->
                      b.content() instanceof Node.Box<?> x
                          && x.style().tooltip().filter(tip::equals).isPresent())
              .orElseThrow()
              .bounds()
              .center();
      app().click(at.x(), at.y());
      quiet();
    }

    /** The middle of the sidebar's first node whose name starts with {@code name}. */
    Point labelled(String name) {
      quiet();
      return app().access().nodes().stream()
          .filter(n ->
              n.access()
                  .label()
                  .filter(l -> l.equals(name) || l.startsWith(name + ","))
                  .isPresent())
          .map(n -> app().access().screen(n.id()).orElseThrow())
          .filter(r -> r.x() < SIDEBAR_EDGE)
          .findFirst()
          .orElseThrow(() -> new AssertionError("no " + name))
          .center();
    }

    /** Clicks the sidebar's node named {@code name}, as a user would. */
    void clickLabel(String name) {
      var at = labelled(name);
      app().click(at.x(), at.y());
      quiet();
    }

    /** Puts the pointer on the sidebar's node named {@code name}. */
    void hoverLabel(String name) {
      var at = labelled(name);
      app().hover(at.x(), at.y());
      quiet();
    }

    void key(String keystroke) {
      app().key(keystroke);
      quiet();
    }

    void enter(Scene scene) {
      switch (scene) {
        case BASE -> {}
        case PROJECT_PICKER -> clickKey("project");
        case BRANCH_PICKER -> clickKey("branch");
        case FIND -> {
          key("mod-f");
          app().type("run");
        }
        case GO_TO_LINE -> {
          key("ctrl-g");
          app().type("3:5");
        }
        case PALETTE -> key("mod-shift-p");
        case GO_TO_FILE -> key("mod-p");
        case SETTINGS -> key("mod-comma");
        case TERMINAL -> runTask("parity", Fixture.TASK);
        case GIT -> key("ctrl-shift-g");
        case UNTITLED -> key("mod-n");
        case SAVE_AS -> key("mod-s");
        case RUN_BUTTONS -> open(Fixture.RUNNABLE);
        case CONFLICTS -> open(Fixture.CONFLICT);
        case EXPAND_SELECTION -> {
          key("mod-up");
          for (int i = 0; i < 5; i++) {
            key("down");
          }
          for (int i = 0; i < 26; i++) {
            key("right");
          }
          key("mod-ctrl-shift-right");
          key("mod-ctrl-shift-right");
        }
        case SEARCH_FILTERS -> {
          key("mod-shift-f");
          filters(Fixture.INCLUDE, Fixture.EXCLUDE);
        }
        case SPLIT -> {
          key("mod-up");
          key("mod-backslash");
        }
        case AGENT_CHAT -> chat();
        case AGENT_CHAT_OPEN -> {
          flip(Fold.STEPS);
          flip(Fold.THOUGHT);
        }
        case AGENT_CHAT_FOLDED -> flip(Fold.TURN);
        case AGENT_SIDEBAR -> sidebar();
        case AGENT_TEAM -> team();
        case AGENT_SWITCHER -> clickTip("Subagents");
        case AGENT_SUBAGENT -> subAgent("a2");
        case AGENT_ENVIRONMENT -> clickTip("Environment");
        case AGENT_MORE -> clickTip("More");
        case AGENT_TRAJECTORY -> tab("TRAJECTORY");
        case AGENT_STATISTICS -> tab("STATISTICS");
        case AGENT_VIEW, AGENT_SIDEBAR_NESTED -> {}
        case AGENT_SIDEBAR_NEEDS -> crew();
        case AGENT_SIDEBAR_SEARCH -> {
          search(true);
          app().type("re");
        }
        case AGENT_SIDEBAR_FILTER -> clickLabel("Filter Sessions");
        case AGENT_SIDEBAR_PINNED -> pin("Notes", true);
        case AGENT_SIDEBAR_HOVER -> {
          hoverLabel("Notes");
          clickLabel("More");
        }
        case AGENT_PLAN_PILL -> plan();
        case AGENT_TIMELINE -> clickKey("plan-pill");
        default -> {
          key("mod-comma");
          settings(scene.section);
        }
      }
      quiet();
    }

    void leave(Scene scene) {
      switch (scene) {
        case AGENT_SUBAGENT -> root();
        case AGENT_TRAJECTORY, AGENT_STATISTICS -> tab("CHAT");
        case BASE,
            SPLIT,
            UNTITLED,
            AGENT_CHAT,
            AGENT_SIDEBAR,
            AGENT_VIEW,
            AGENT_SIDEBAR_NEEDS,
            AGENT_SIDEBAR_NESTED,
            AGENT_TEAM,
            AGENT_PLAN_PILL,
            AGENT_TIMELINE -> {}
        case AGENT_SIDEBAR_SEARCH -> search(false);
        case AGENT_SIDEBAR_FILTER -> key("escape");
        case AGENT_SIDEBAR_PINNED -> pin("Notes", false);
        case AGENT_SIDEBAR_HOVER -> {
          key("escape");
          app().hover(WINDOW.width() / 2f, WINDOW.height() / 2f);
        }
        case AGENT_CHAT_OPEN -> {
          flip(Fold.STEPS);
          flip(Fold.THOUGHT);
        }
        case AGENT_CHAT_FOLDED -> flip(Fold.TURN);
        case SAVE_AS -> {
          key("escape");
          key("mod-w");
        }
        case RUN_BUTTONS, CONFLICTS -> key("mod-w");
        case EXPAND_SELECTION -> key("mod-up");
        case SEARCH_FILTERS -> {
          filters("", "");
          key("mod-shift-e");
        }
        case FIND, GO_TO_LINE, PALETTE, GO_TO_FILE, SETTINGS, PROJECT_PICKER, BRANCH_PICKER ->
            key("escape");
        case TERMINAL -> key("ctrl-backquote");
        case GIT -> key("mod-shift-e");
        default -> key("escape");
      }
      quiet();
    }
  }

  /** Further right than any of the sidebar's nodes, and left of the content. */
  private static final float SIDEBAR_EDGE = 280;

  private static final class PadDriver extends Driver {

    private final Headless<Pad.Model, Pad.Msg> app;
    private final Path root;
    private final Path sessions;
    private final SessionFiles store;

    PadDriver(
        Path root,
        boolean dark,
        ProcessPort processes,
        SkiaText text,
        RenderOptions o,
        Path keymap) {
      super(text, o);
      this.root = root;
      this.sessions = root.resolveSibling("pad-sessions");
      this.store = new SessionFiles(sessions, Fixture.NOW, () -> Fixture.NOW);
      this.app =
          Headless.start(
              PadParity.program(root, dark, processes, keymap, store),
              WINDOW,
              text,
              Platform.MAC,
              true);
      app.settle().send(PadParity.showEditor()).settle();
      app.send(PadParity.toggle(root.resolve("src"))).settle();
      app.send(PadParity.open(root.resolve(Fixture.FILE))).settle();
      quiet();
    }

    @Override
    Headless<?, ?> app() {
      return app;
    }

    @Override
    void quiet() {
      for (int i = 0; i < 6; i++) {
        app.settle().advance(Duration.ofMillis(250)).settle();
        pause();
      }
    }

    @Override
    void settings(String section) {
      app.send(PadParity.settingsSection(section)).settle();
    }

    @Override
    void filters(String include, String exclude) {
      app.send(PadParity.include(include)).settle();
      app.send(PadParity.exclude(exclude)).settle();
    }

    @Override
    void open(String file) {
      app.send(PadParity.open(root.resolve(file))).settle();
    }

    @Override
    void chat() {
      for (var msg : PadParity.showChat(Fixture.session("parity"), root)) {
        app.send(msg).settle();
      }
    }

    @Override
    void flip(Fold fold) {
      var m = app.state();
      app.send(
              switch (fold) {
                case TURN -> PadParity.flipTurn(m, 0);
                case STEPS -> PadParity.flipSteps(m, "c1");
                case THOUGHT -> PadParity.flipThought(m, 1);
              })
          .settle();
    }

    @Override
    void sidebar() {
      try {
        for (var k : Fixture.KEPT) {
          long at = Fixture.NOW - k.ago();
          new SessionFiles(sessions, at, () -> at).save(k.id(), Fixture.kept(k), root);
        }
        app.send(PadParity.listed(store)).settle();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      app.send(PadParity.showAgent()).settle();
    }

    @Override
    void team() {
      app.send(PadParity.reopen(Fixture.orchestrated("parity"), root)).settle();
    }

    @Override
    void tab(String tab) {
      app.send(PadParity.showTab(app.state(), tab)).settle();
    }

    @Override
    void subAgent(String agent) {
      app.send(PadParity.showSubAgent(app.state(), agent)).settle();
    }

    @Override
    void root() {
      app.send(PadParity.showRoot(app.state())).settle();
    }

    @Override
    void crew() {
      var shown = PadParity.session(app.state());
      for (var c : Fixture.CREW) {
        app.send(PadParity.reopen(Fixture.crew("c", c), root, "crew-" + c.title())).settle();
      }
      for (var c : Fixture.CREW) {
        if (!c.parent().isEmpty()) {
          app.send(PadParity.spawn(app.state(), c.title(), c.parent())).settle();
        }
      }
      app.send(PadParity.pick(app.state(), shown)).settle();
      for (var c : Fixture.CREW) {
        if (c.stands() == Fixture.Stands.REPLIED) {
          for (var e : Fixture.REPLY) {
            app.send(PadParity.event(app.state(), c.title(), e)).settle();
          }
        }
      }
    }

    @Override
    void pin(String title, boolean on) {
      app.send(PadParity.pin(app.state(), title, on)).settle();
    }

    @Override
    void search(boolean open) {
      app.send(PadParity.search(open)).settle();
    }

    @Override
    void plan() {
      app.send(PadParity.plan(app.state(), Fixture.PLAN)).settle();
    }

    @Override
    void runTask(String title, String line) {
      app.send(PadParity.run(title, root, line)).settle();
      long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
      while (PadParity.terminalRunning(app.state()) && System.nanoTime() < end) {
        app.settle();
        pause();
      }
    }
  }

  private final class StudioDriver extends Driver {

    private final Headless<Studio, Message> app;
    private final Path root;

    StudioDriver(Path root, SkiaText text, RenderOptions o) {
      super(text, o);
      this.root = root;
      this.app = Headless.start(programs.get(), WINDOW, text, Platform.MAC, true).settle();
      app.send(new FilesMessage.Open(root)).settle();
      app.send(new FilesMessage.Toggle(root.resolve("src"))).settle();
      app.send(new EditorMessage.Open(root.resolve(Fixture.FILE))).settle();
      quiet();
    }

    @Override
    Headless<?, ?> app() {
      return app;
    }

    @Override
    void quiet() {
      for (int i = 0; i < 6; i++) {
        drain();
        app.advance(Duration.ofMillis(250)).settle();
        pause();
      }
      drain();
    }

    private void drain() {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
    }

    @Override
    void settings(String section) {
      app.send(new SettingsMessage.Pick(Setting.Section.valueOf(section))).settle();
    }

    @Override
    void filters(String include, String exclude) {
      app.send(new ProjectSearchMessage.Include(include)).settle();
      app.send(new ProjectSearchMessage.Exclude(exclude)).settle();
    }

    @Override
    void open(String file) {
      app.send(new EditorMessage.Open(root.resolve(file))).settle();
    }

    @Override
    void chat() {
      var id = app.state().agent().session().id();
      var saved = new SavedSession(Fixture.session(id), root.toString(), 0);
      app.send(new AgentMessage.Loaded(Optional.of(root), id, Result.ok(saved))).settle();
      app.send(new AgentMessage.Show(true)).settle();
    }

    @Override
    void flip(Fold fold) {
      var id = app.state().agent().session().id();
      app.send(
              new AgentMessage.Flip(
                  switch (fold) {
                    case TURN -> Agent.turn(id, 0);
                    case STEPS -> Agent.steps(id, "c1");
                    case THOUGHT -> Agent.thought(id, 1);
                  }))
          .settle();
    }

    @Override
    void sidebar() {
      var folder = Optional.of(root);
      try {
        for (var k : Fixture.KEPT) {
          var at = InstantSource.fixed(Instant.ofEpochMilli(Fixture.NOW - k.ago()));
          new SessionStore(home, at).save(folder, k.id(), Fixture.kept(k));
        }
        var open = app.state().agent().sessions().stream().map(Session::id).toList();
        var files = new SessionStore(home).list(folder);
        app.send(new AgentMessage.Listed(folder, open, Result.ok(files))).settle();
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
      app.send(new WindowMessage.ShowAgent()).settle();
    }

    @Override
    void team() {
      var id = app.state().agent().session().id();
      var saved = new SavedSession(Fixture.orchestrated(id), root.toString(), 0);
      app.send(new AgentMessage.Loaded(Optional.of(root), id, Result.ok(saved))).settle();
    }

    @Override
    void tab(String tab) {
      var id = app.state().agent().session().id();
      app.send(new HeaderMessage.ShowTab(id, SessionHeader.Tab.valueOf(tab))).settle();
    }

    @Override
    void subAgent(String agent) {
      app.send(new HeaderMessage.ShowAgent(app.state().agent().session().id(), agent)).settle();
    }

    @Override
    void root() {
      app.send(new HeaderMessage.ShowRoot(app.state().agent().session().id())).settle();
    }

    @Override
    void crew() {
      var folder = Optional.of(root);
      var shown = app.state().agent().session().id();
      for (var c : Fixture.CREW) {
        app.send(new AgentMessage.NewSession()).settle();
        var id = app.state().agent().session().id();
        var saved = new SavedSession(Fixture.crew(id, c), root.toString(), 0);
        app.send(new AgentMessage.Loaded(folder, id, Result.ok(saved))).settle();
      }
      for (var c : Fixture.CREW) {
        if (!c.parent().isEmpty()) {
          app.send(new SidebarMessage.Spawned(id(c.title()), id(c.parent()))).settle();
        }
      }
      app.send(new AgentMessage.Select(shown)).settle();
      for (var c : Fixture.CREW) {
        if (c.stands() == Fixture.Stands.REPLIED) {
          for (var e : Fixture.REPLY) {
            app.send(new AgentMessage.Event(id(c.title()), e)).settle();
          }
        }
      }
    }

    private String id(String title) {
      return app.state().agent().sessions().stream()
          .filter(s -> s.title().equals(title))
          .findFirst()
          .orElseThrow()
          .id();
    }

    @Override
    void pin(String title, boolean on) {
      app.send(new SidebarMessage.Pin(id(title), on)).settle();
    }

    @Override
    void search(boolean open) {
      app.send(new SidebarMessage.Search(open)).settle();
    }

    @Override
    void plan() {
      var id = app.state().agent().session().id();
      app.send(new AgentMessage.Event(id, new AgentEvent.Todos(Fixture.PLAN))).settle();
    }

    @Override
    void runTask(String title, String line) {
      app.send(new TerminalMessage.Run(title, line)).settle();
      long end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
      while (app.state().terminals().shown().map(TermTab::running).orElse(true)
          && System.nanoTime() < end) {
        drain();
        pause();
      }
    }
  }

  private static void pause() {
    try {
      Thread.sleep(40);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
