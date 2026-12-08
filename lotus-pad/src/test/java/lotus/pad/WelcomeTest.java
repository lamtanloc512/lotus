package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Theme;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.SessionFiles;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * A launch with no folder shows the welcome screen and touches nothing on disk: no listing, index,
 * watcher, git, workspace or agent run, and never the home folder. A recent folder or Open Folder
 * opens a folder as a launch would.
 */
class WelcomeTest {

  private Path home;
  private Path project;
  private Optional<Path> chosen = Optional.empty();
  private final List<Set<Path>> watched = new CopyOnWriteArrayList<>();
  private final List<String> git = new CopyOnWriteArrayList<>();
  private final List<Path> remembered = new CopyOnWriteArrayList<>();
  private final List<String> asked = new CopyOnWriteArrayList<>();
  private boolean ready = true;
  private WorkspaceTest.Memory workspaces;

  @BeforeTry
  void folders() throws IOException {
    home = Files.createTempDirectory("welcome-home").toRealPath();
    Files.createDirectories(home.resolve("Documents"));
    Files.writeString(home.resolve("Documents/private.txt"), "mine\n");
    Files.writeString(home.resolve("notes.txt"), "notes\n");
    project = Files.createDirectories(home.resolve("code/acme"));
    Files.writeString(project.resolve("A.java"), "class A {}\n");
    workspaces = new WorkspaceTest.Memory();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(home)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  /** Follows nothing but notes every folder set it is told to watch. */
  private final class Watching implements Pad.Watcher {
    @Override
    public void watch(Set<Path> folders) {
      watched.add(Set.copyOf(folders));
    }

    @Override
    public void run(Consumer<Set<Path>> changed) {}
  }

  /** Git that is there, notes every call with the folder it names, and finds no repository. */
  private GitPort recordingGit() {
    return (GitPort)
        Proxy.newProxyInstance(
            GitPort.class.getClassLoader(),
            new Class<?>[] {GitPort.class},
            (proxy, method, args) -> {
              if (method.getName().equals("available")) {
                return true;
              }
              git.add(method.getName() + " " + (args == null ? "" : String.valueOf(args[0])));
              try {
                return method.invoke(GitPort.NONE, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }

  /** An agent that notes every request it is asked to run. */
  private final class Asked implements AgentPort {
    @Override
    public List<Catalog.Entry> models(AgentSettings s) {
      return List.of();
    }

    @Override
    public void run(
        Path folder, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
      asked.add(folder + ": " + request);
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
      return ready;
    }

    @Override
    public String model() {
      return "asked";
    }

    @Override
    public String saveKey(String key) {
      return "asked";
    }
  }

  private Headless<Pad.Model, Pad.Msg> launch(Prefs prefs) {
    var env =
        new Pad.Env(
            () -> {},
            () -> chosen,
            remembered::add,
            new Asked(),
            p -> {},
            new Watching(),
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            new SessionFiles(
                home.resolve(".lotuspad/sessions"), 1_700_000_000_000L, () -> 1_700_000_000_000L),
            recordingGit(),
            ProcessPort.NONE,
            HotExit.Backups.NONE,
            workspaces);
    return Headless.start(
            Lotuspad.welcome(
                home,
                Theme.light(),
                Optional.empty(),
                env,
                PadView.Chrome.PLAIN,
                prefs,
                UserKeys.NONE),
            Size.of(1300, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Prefs withRecent() {
    return Prefs.DEFAULT.projects(List.of(home, project));
  }

  @Example
  void aLaunchWithNoFolderShowsTheWelcomeAndTouchesNothing() {
    var app = launch(withRecent());
    app.type("hello").key("enter").settle().advance(Duration.ofSeconds(5)).idle();
    var m = app.state();
    assertThat(m.welcome()).isTrue();
    assertThat(app.dump())
        .contains("Lotuspad", "Open Folder", "acme", "AI Settings")
        .doesNotContain("notes.txt", "Documents");
    assertThat(m.index()).isEmpty();
    assertThat(m.listings()).isEmpty();
    assertThat(m.docs()).isEmpty();
    assertThat(watched).isEmpty();
    assertThat(git).isEmpty();
    assertThat(workspaces.writes).isEmpty();
    assertThat(remembered).isEmpty();
    assertThat(asked).isEmpty();
    assertThat(app.overlay().editors()).isEmpty(); // no composer to ask the agent in
    assertThat(Welcome.recent(m)).containsExactly(project);
  }

  @Example
  void pressingARecentFolderOpensItAsALaunchWould() {
    var app = launch(withRecent());
    app.clickOn("acme").settle();
    var m = app.state();
    assertThat(m.welcome()).isFalse();
    assertThat(m.root()).isEqualTo(project);
    assertThat(m.index()).contains(project.resolve("A.java"));
    assertThat(m.listings()).containsKey(project).doesNotContainKey(home);
    assertThat(watched)
        .isNotEmpty()
        .allSatisfy(set -> assertThat(set).contains(project).doesNotContain(home));
    assertThat(git).isNotEmpty().noneMatch(call -> call.endsWith(" " + home));
    assertThat(remembered).containsExactly(project);
    assertThat(app.overlay().editors()).isNotEmpty(); // the composer
    app.type("hello").key("enter").settle().advance(Duration.ofSeconds(2)).idle();
    assertThat(asked).containsExactly(project + ": hello");
  }

  /**
   * With no model ready, a folder opened from the welcome screen lands in the Editor and asks
   * nothing (ADR 0106); with one, in the Agent view as before.
   */
  @Example
  void aFolderOpenedWithNoModelLandsInTheEditor() {
    ready = false;
    var app = launch(withRecent());
    app.clickOn("acme").settle();
    assertThat(app.state().harness().view()).isEqualTo(Harness.View.EDITOR);
    assertThat(app.state().harness().dialog()).isEmpty();
    assertThat(app.dump()).doesNotContain("Connect a model");
    ready = true;
    var again = launch(withRecent());
    again.clickOn("acme").settle();
    assertThat(again.state().harness().view()).isEqualTo(Harness.View.AGENT);
  }

  @Example
  void openFolderItsKeyAndCancellingIt() {
    var app = launch(Prefs.DEFAULT);
    assertThat(Welcome.recent(app.state())).isEmpty();
    app.key("mod-o").settle();
    assertThat(app.state().welcome()).isTrue();
    chosen = Optional.of(project);
    app.clickOn("Open Folder…").settle();
    assertThat(app.state().welcome()).isFalse();
    assertThat(app.state().root()).isEqualTo(project);
  }

  @Example
  void aFileAskedForBeforeAFolderIsOpenSaysToOpenOne() {
    var app = launch(Prefs.DEFAULT);
    app.send(new Pad.Open(home.resolve("notes.txt"), true)).settle();
    app.send(new SettingsFile.EditProject()).settle();
    assertThat(app.state().docs()).isEmpty();
    assertThat(app.dump()).contains("Open a folder first");
    assertThat(home.resolve(".lotuspad/settings.json")).doesNotExist();
  }

  @Example
  void theAgentsSettingsOpenFromTheWelcome() {
    var app = launch(Prefs.DEFAULT);
    app.clickOn("AI Settings").settle();
    assertThat(app.state().harness().dialog()).isPresent();
    assertThat(app.state().welcome()).isTrue();
  }

  @Example
  void theHomeFolderIsNeverOpenedUnlessAskedFor() {
    assertThat(Lotuspad.launchFolder(Optional.empty(), Optional.empty(), home)).isEmpty();
    assertThat(Lotuspad.launchFolder(Optional.empty(), Optional.of(home), home)).isEmpty();
    assertThat(Lotuspad.launchFolder(Optional.empty(), Optional.of(project), home))
        .contains(project);
    assertThat(Lotuspad.launchFolder(Optional.of(home), Optional.of(project), home)).contains(home);
    assertThat(Lotuspad.launchFolder(Optional.of(project), Optional.empty(), home))
        .contains(project);
  }
}
