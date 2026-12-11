package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * The Agent view's sidebar (ADR 0114, ADR 0124): a New Session button, and under each project its
 * sessions, of this run and kept from earlier ones, each with its age, the one shown selected;
 * pressing one opens it, as History does. The places, Needs you, search, filter, pins and started
 * sessions are {@link AgentSidebarTest}'s.
 */
class SidebarSessionsTest {

  private static final long LAUNCH = 1_700_000_000_000L;

  private Path root;
  private Path kept;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("sidebar-project");
    kept = Files.createTempDirectory("sidebar-sessions").resolve("sessions");
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, kept.getParent())) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Answers every request at once and finishes the turn. */
  private static final class Answering implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.Text("b1", "Done: " + request));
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

  /** A run of Lotuspad launched at {@code launch} whose clock reads {@code clock}. */
  private Headless<Pad.Model, Pad.Msg> launch(long launch, AtomicLong clock) {
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new Answering(),
            p -> {},
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(kept, launch, clock::get));
    return Headless.start(
            Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1920, 1080),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static void ask(Headless<Pad.Model, Pad.Msg> app, String request) {
    app.type(request).key("enter").settle();
  }

  @Example
  void aSessionKeptInAnEarlierRunIsARowThatOpensIt() {
    var clock = new AtomicLong(LAUNCH);
    ask(launch(LAUNCH, clock), "Say hello");
    clock.set(LAUNCH + 3 * 3_600_000L);
    var second = launch(clock.get(), clock);
    assertThat(second.dump()).contains("text \"Say hello\"").contains("text \"3h\"");
    assertThat(second.state().harness().session().title()).isNotEqualTo("Say hello");

    second.press("Say hello").settle();

    var h = second.state().harness();
    assertThat(h.session().title()).isEqualTo("Say hello");
    assertThat(h.session().items()).anyMatch(i -> i instanceof Session.User);
    assertThat(h.layout().tabs()).contains(h.session().id());
    assertThat(selected(second)).containsExactly("Say hello");
  }

  @Example
  void aSessionOfThisRunIsARowThatShowsItAgain() {
    var clock = new AtomicLong(LAUNCH);
    var app = launch(LAUNCH, clock);
    ask(app, "First job");
    var first = app.state().harness().session().id();
    clock.addAndGet(5 * 60_000L);
    app.press("New Session").settle();
    ask(app, "Second job");
    assertThat(app.state().harness().session().id()).isNotEqualTo(first);
    assertThat(selected(app)).containsExactly("Second job");

    app.press("First job").settle();

    assertThat(app.state().harness().session().id()).isEqualTo(first);
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.AGENT);
    assertThat(selected(app)).containsExactly("First job");
  }

  @Example
  void newSessionStartsAnEmptySessionAndShowsIt() {
    var clock = new AtomicLong(LAUNCH);
    var app = launch(LAUNCH, clock);
    ask(app, "First job");
    int before = app.state().harness().sessions().size();

    app.press("New Session").settle();

    var h = app.state().harness();
    assertThat(h.sessions()).hasSize(before + 1);
    assertThat(h.session().items()).isEmpty();
    assertThat(h.view()).isEqualTo(Harness.View.AGENT);
    assertThat(app.dump()).contains("text \"First job\"");
    assertThat(selected(app)).containsExactly(h.session().title());
  }

  @Example
  void aProjectShowsItsLatestSessionsAndMoreWhenAsked() {
    var clock = new AtomicLong(LAUNCH);
    var first = launch(LAUNCH, clock);
    for (int i = 1; i <= ProjectSessions.SHOWN + 2; i++) {
      clock.addAndGet(60_000L);
      if (i > 1) {
        first.press("New Session").settle();
      }
      ask(first, "Job " + i);
    }
    clock.addAndGet(60_000L);
    var second = launch(clock.get(), clock);
    var dump = second.dump();
    assertThat(dump)
        .as("the new run's own session, then the latest kept ones")
        .contains("text \"New session\"")
        .contains("text \"Job " + (ProjectSessions.SHOWN + 2) + "\"")
        .contains("text \"Job 4\"")
        .doesNotContain("text \"Job 3\"")
        .doesNotContain("text \"Job 1\"")
        .contains("text \"Show more\"");

    second.press("Show more").settle();

    assertThat(second.dump())
        .contains("text \"Job 1\"")
        .contains("text \"Job 3\"")
        .contains("text \"Show less\"");

    second.press("Show less").settle();

    assertThat(second.dump()).doesNotContain("text \"Job 3\"").contains("text \"Show more\"");
  }

  @Example
  void aKeptSessionsRowPinsItAndDeletesItWithAnAlert() throws IOException {
    var clock = new AtomicLong(LAUNCH);
    var first = launch(LAUNCH, clock);
    ask(first, "Old job");
    clock.addAndGet(60_000L);
    first.press("New Session").settle();
    ask(first, "Newer job");
    clock.addAndGet(60_000L);
    var second = launch(clock.get(), clock);
    assertThat(AgentSidebarTest.titles(second)).containsSubsequence("Newer job", "Old job");

    second.rightClick("Old job").settle();
    second.press("Pin").settle();

    assertThat(AgentSidebarTest.titles(second)).first().isEqualTo("Old job");
    assertThat(Workspace.of(second.state(), new SessionFiles(kept, clock.get(), clock::get)).pins())
        .hasSize(1);

    int files;
    try (var list = Files.list(kept)) {
      files = (int) list.count();
    }
    second.rightClick("Old job").settle();
    second.press("Delete…").settle();
    second.press("Delete").settle();

    assertThat(AgentSidebarTest.titles(second)).doesNotContain("Old job");
    assertThat(second.state().projects().sidebar().pins()).isEmpty();
    try (var list = Files.list(kept)) {
      assertThat(list.count()).isEqualTo(files - 1);
    }
  }

  /** The titles of the session rows drawn on a fill: at rest, only the selected one has one. */
  private static List<String> selected(Headless<Pad.Model, Pad.Msg> app) {
    var lines = app.dump().lines().toList();
    var out = new ArrayList<String>();
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains("key=session:") && lines.get(i).contains(" background=#")) {
        for (int j = i + 1; j < lines.size(); j++) {
          var title = Pattern.compile("text \"([^\"]*)\"").matcher(lines.get(j));
          if (title.find()) {
            out.add(title.group(1));
            break;
          }
        }
      }
    }
    return out;
  }
}
