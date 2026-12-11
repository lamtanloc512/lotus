package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionFiles;
import lotus.pad.agent.SessionList;
import lotus.pad.agent.SessionStore;
import lotus.pad.lsp.LanguagePort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Lotuspad keeps its sessions: written when a turn ends or pauses, listed in History in the next
 * run, reopened.
 */
class SessionKeepTest {

  private Path root;
  private Path kept;

  @BeforeTry
  void folders() throws IOException {
    root = Files.createTempDirectory("keep-project");
    kept = Files.createTempDirectory("keep-sessions").resolve("sessions");
  }

  @AfterTry
  void clean() throws IOException {
    for (var dir : List.of(root, kept.getParent())) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Pauses for approval on the first request, then reports an edit and finishes once answered. */
  private static final class Scripted implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    final List<String> requests = new ArrayList<>();

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      requests.add(request);
      emit.accept(new AgentEvent.Text("b1", "On it."));
      emit.accept(new AgentEvent.ToolCall("c1", "edit_file", "{\"path\":\"a.txt\"}", "a.txt"));
      emit.accept(new AgentEvent.Approval("r1", List.of("c1")));
    }

    @Override
    public void answer(
        Path folder,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode mode,
        Consumer<AgentEvent> emit) {
      emit.accept(new AgentEvent.FileChanged("a.txt", "", "hello\nwörld \"quoted\"\t\n"));
      emit.accept(new AgentEvent.ToolResult("c1", "Edited a.txt", AgentEvent.Outcome.DONE));
      emit.accept(new AgentEvent.Text("b2", "Done."));
      emit.accept(new AgentEvent.Finished("", false));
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

  private Scripted agent;

  /** A run of Lotuspad on {@code folder}: its own launch, over the shared sessions folder. */
  private Headless<Pad.Model, Pad.Msg> launch(Path folder, long now) {
    return launch(folder, now, new ArrayList<>());
  }

  /** A run whose Reveal in Finder adds the file to {@code revealed}. */
  private Headless<Pad.Model, Pad.Msg> launch(Path folder, long now, List<Path> revealed) {
    agent = new Scripted();
    var shell =
        new Pad.Shell() {
          @Override
          public void reveal(Path file) {
            revealed.add(file);
          }

          @Override
          public void trash(Path file) {}

          @Override
          public void copy(String text) {}
        };
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            agent,
            p -> {},
            Pad.Watcher.NONE,
            shell,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(kept, now, () -> now));
    return Headless.start(
            Lotuspad.program(folder, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static void history(Headless<Pad.Model, Pad.Msg> app) {
    app.send(new Menus.ShowMenu(new Menus.History(), new Anchor(500, 10, 1300, 820, 28, 28)))
        .settle();
  }

  private List<String> files() throws IOException {
    if (!Files.isDirectory(kept)) {
      return List.of();
    }
    try (var names = Files.list(kept)) {
      return names.map(p -> p.getFileName().toString()).sorted().toList();
    }
  }

  @Example
  void aFinishedTurnIsKeptAndComesBackInTheNextRun() throws IOException {
    var first = launch(root, 1_700_000_000_000L);
    first.type("Say hello").key("enter").settle().press("Allow").settle();
    assertThat(files()).hasSize(1);

    var second = launch(root, 1_700_000_100_000L);
    assertThat(second.state().harness().library().stored()).hasSize(1);
    assertThat(second.state().harness().sessions())
        .hasSize(1); // the new run starts with a new session
    history(second);
    assertThat(second.dump())
        .contains("text \"Today\"")
        .contains("text \"Say hello\"")
        .contains("1 min ago")
        .contains("1 changed");

    Pressing.visible(second, "Say hello").settle();
    var h = second.state().harness();
    assertThat(h.session().id()).isEqualTo("s2");
    assertThat(h.session().title()).isEqualTo("Say hello");
    assertThat(h.session().phase()).isEqualTo(Session.Phase.IDLE);
    assertThat(h.session().changes().get("a.txt").after()).isEqualTo("hello\nwörld \"quoted\"\t\n");
    assertThat(h.session().items())
        .extracting(Object::getClass)
        .contains((Class) Session.User.class, (Class) Session.Tool.class);
    assertThat(h.layout().tabs()).contains("s2");
    assertThat(second.dump())
        .contains("text \"Done.\"")
        .contains(HarnessView.REOPENED)
        .doesNotContain(
            "text \"CHANGES\""); // the changes are in the right panel, whose button counts them
    second.send(new Harness.ToggleRight()).settle();
    assertThat(second.dump()).contains("text \"Changes\"").contains("text \"a.txt\"");

    history(second);
    assertThat(second.dump()).doesNotContain("text \"Today\""); // it is open now
  }

  /**
   * The model of a later run does not remember a reopened session: the first request after
   * reopening carries the conversation so far, the next one does not.
   */
  @Example
  void aReopenedSessionIsReplayedToTheModelOnce() {
    launch(root, 1_700_000_000_000L)
        .type("Say hello")
        .key("enter")
        .settle()
        .press("Allow")
        .settle();
    var second = launch(root, 1_700_000_100_000L);
    history(second);
    Pressing.visible(second, "Say hello").settle().type("And again").key("enter").settle();
    assertThat(agent.requests).hasSize(1);
    assertThat(agent.requests.getFirst())
        .startsWith(Replay.HEAD.strip().substring(0, 30))
        .contains("User: Say hello")
        .contains("Agent: Done.")
        .endsWith("And again");
    assertThat(second.dump()).doesNotContain(HarnessView.REOPENED);
    second.press("Allow").settle().type("Once more").key("enter").settle();
    assertThat(agent.requests.getLast()).isEqualTo("Once more");
  }

  /** Continuing a reopened session writes to the file it came from, not to a second one. */
  @Example
  void continuingAReopenedSessionKeepsItsOwnFile() throws IOException {
    launch(root, 1_700_000_000_000L)
        .type("Say hello")
        .key("enter")
        .settle()
        .press("Allow")
        .settle();
    var before = files();
    var second = launch(root, 1_700_000_100_000L);
    history(second);
    Pressing.visible(second, "Say hello").settle().type("And again").key("enter").settle();
    assertThat(files()).isEqualTo(before);
    var third = launch(root, 1_700_000_200_000L);
    history(third);
    assertThat(third.dump()).contains("text \"Say hello\"");
    Pressing.visible(third, "Say hello").settle();
    assertThat(
            third.state().harness().session().items().stream()
                .filter(i -> i instanceof Session.User)
                .count())
        .isEqualTo(2);
  }

  /**
   * A session that paused for approval is kept; read back, it is idle and says the run did not
   * finish.
   */
  @Example
  void aSessionKeptWhileWaitingComesBackInterrupted() {
    launch(root, 1_700_000_000_000L).type("Say hello").key("enter").settle(); // never answered
    var second = launch(root, 1_700_000_100_000L);
    history(second);
    Pressing.visible(second, "Say hello").settle();
    var s = second.state().harness().session();
    assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
    assertThat(s.items().getLast()).isEqualTo(new Session.Notice(Session.INTERRUPTED, true));
    assertThat(second.dump()).contains(Session.INTERRUPTED);
  }

  /**
   * Quitting while the agent works keeps what was said since the last turn ended, which is not
   * saved as it streams.
   */
  @Example
  void quittingKeepsAWorkingSessionAsItStands() {
    var app = launch(root, 1_700_000_000_000L);
    app.type("Say hello").key("enter").settle();
    var id = app.state().harness().session().id();
    app.send(new Harness.Event(id, new AgentEvent.Text("b9", "Streamed after the pause.")))
        .settle();
    app.send(new Pad.Quit()).settle();
    var second = launch(root, 1_700_000_100_000L);
    history(second);
    Pressing.visible(second, "Say hello").settle();
    assertThat(second.dump()).contains("Streamed after the pause.").contains(Session.INTERRUPTED);
  }

  @Example
  void anEmptySessionIsNotKept() throws IOException {
    var app = launch(root, 1_700_000_000_000L);
    app.key("mod-n").settle();
    assertThat(files()).isEmpty();
  }

  @Example
  void deletingASessionDeletesItsFile() throws IOException {
    var app = launch(root, 1_700_000_000_000L);
    app.type("Say hello").key("enter").settle().press("Allow").settle();
    assertThat(files()).hasSize(1);
    app.send(new Menus.DeleteSession(0)).settle();
    assertThat(files()).isEmpty();
    assertThat(launch(root, 1_700_000_100_000L).state().harness().library().stored()).isEmpty();
  }

  @Example
  void anotherProjectsSessionsAreNotListed() throws IOException {
    var other = Files.createTempDirectory("keep-other");
    try {
      launch(other, 1_700_000_000_000L).type("Elsewhere").key("enter").settle();
      assertThat(files()).hasSize(1);
      var app = launch(root, 1_700_000_100_000L);
      history(app);
      assertThat(app.dump()).doesNotContain("Elsewhere").doesNotContain("text \"Today\"");
    } finally {
      Files.deleteIfExists(other);
    }
  }

  @Example
  void aDamagedFileIsAQuietRowWithItsReasonAndRevealsItself() throws IOException {
    Files.createDirectories(kept);
    Files.writeString(kept.resolve("20261203-103111-d3ba-s1.session"), "lotus-session\t99\n");
    var revealed = new ArrayList<Path>();
    var app = launch(root, 1_700_000_000_000L, revealed);
    history(app);
    assertThat(app.dump())
        .contains("text \"Session from ")
        .contains("cannot be read\"")
        .contains("newer Lotuspad")
        .contains("Reveal in Finder")
        .doesNotContain("Unreadable");
    var row =
        SessionList.unreadable(
            new SessionStore.Entry("20261203-103111-d3ba-s1", Result.err("x"), kept),
            ZoneId.systemDefault());
    app.press(row).settle();
    assertThat(revealed).containsExactly(kept.resolve("20261203-103111-d3ba-s1.session"));
    assertThat(app.dump()).doesNotContain("Could not open the session");
    assertThat(app.state().harness().sessions()).hasSize(1);
  }

  @Example
  void aDamagedFileWithNoTimeInItsNameStillHasAQuietRow() throws IOException {
    Files.createDirectories(kept);
    Files.writeString(kept.resolve("old.session"), "lotus-session\t99\n");
    var app = launch(root, 1_700_000_000_000L);
    history(app);
    assertThat(app.dump())
        .contains("text \"Session \u2014 cannot be read\"")
        .contains("newer Lotuspad");
  }

  @Example
  void aLongHistoryScrollsInsideTheWindowAndGroupsByDay() throws IOException {
    Files.createDirectories(kept);
    for (int i = 0; i < 60; i++) {
      long at = 1_700_000_000_000L - i * 43_200_000L;
      var store = new SessionFiles(kept, at, () -> at);
      var s =
          Session.apply(
              Session.start("s1", Session.Mode.ASK).ask("Task " + i),
              new AgentEvent.Finished("", false));
      store.save(store.name("s1"), s, root);
    }
    var app = launch(root, 1_700_000_000_000L);
    history(app);
    assertThat(app.dump())
        .contains("text \"Today\"")
        .contains("text \"Yesterday\"")
        .contains("scrollY");
  }
}
