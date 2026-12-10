package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Loop;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.Untitled;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.workspace.WorkspaceMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.terminal.Consoles;
import lotus.studio.infrastructure.workspace.WindowCloser;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the Settings page promises, end to end, headless, on a real folder: a project's {@code
 * .lotuspad/settings.json} is read over the user's settings when its folder opens and again when it
 * changes, and its Project button makes and opens it; New File makes an untitled document that ⌘S
 * saves through Save As, that ⌘W asks before losing, and that quitting keeps for the next launch;
 * the terminal panel's shells start again in their folders at the next launch.
 */
@QuarkusTest
class StudioPromisesTest {

  private static final Duration WAIT = Duration.ofSeconds(15);

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WorkspaceStore store;
  @Inject Inbox inbox;
  @Inject Consoles consoles;
  @Inject WindowCloser closer;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    delete(folder.root());
    project = Files.createTempDirectory("studio-promises").toRealPath();
    Files.writeString(project.resolve("a.txt"), "one\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    delete(project);
    delete(folder.root());
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> launch() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private Headless<Studio, Message> opened() {
    return launch().send(new FilesMessage.Open(project)).settle();
  }

  private boolean await(Headless<Studio, Message> app, Predicate<Headless<Studio, Message>> done)
      throws InterruptedException {
    var deadline = Instant.now().plus(WAIT);
    while (!done.test(app) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(100);
    }
    return done.test(app);
  }

  @Test
  void aProjectsSettingsAreReadOverTheUsersAndFollowedOnDisk() throws Exception {
    var dir = Files.createDirectories(project.resolve(".lotuspad"));
    Files.writeString(
        dir.resolve("settings.json"),
        "// this project\n{\"project_panel\": {\"compact_packages\": false}, \"autosave\": \"after_delay\"}\n");
    var app = opened();
    assertThat(app.state().settings().compactPackages()).isTrue();
    assertThat(app.state().inUse().compactPackages()).isFalse();
    assertThat(app.state().folder().panel().compact()).isFalse();
    assertThat(app.state().inUse().saving().autosave()).isFalse();

    Thread.sleep(300);
    Files.writeString(dir.resolve("settings.json"), "{\"confirm_quit\": true}\n");
    assertThat(await(app, a -> a.state().inUse().closing().confirmQuit())).isTrue();
    assertThat(app.state().inUse().compactPackages()).isTrue();
    assertThat(app.state().settings().closing().confirmQuit()).isFalse();
    assertThat(app.state().notice()).isEqualTo("This project's settings are in use");
  }

  @Test
  void theProjectButtonMakesTheProjectsSettingsFileAndOpensIt() throws Exception {
    var app = opened();
    app.send(new SettingsMessage.Show()).settle();
    app.clickOn("Project").settle();
    var file = project.resolve(".lotuspad/settings.json");
    assertThat(Files.readString(file)).startsWith("// Settings for this project");
    assertThat(app.state().editors().shown()).contains(file);
    assertThat(app.state().settingsPage()).isEmpty();
  }

  @Test
  void projectWithNoFolderSaysToOpenOne() {
    var app = launch().send(new SettingsMessage.EditProject()).settle();
    assertThat(app.state().notice()).startsWith("Open a folder first");
  }

  @Test
  void theTitleBarsPlusMakesAnUntitledDocumentThatSaveAsWrites() throws Exception {
    var app = opened();
    var plus =
        app.access().nodes().stream()
            .filter(n -> n.name().equals("New File"))
            .findFirst()
            .orElseThrow()
            .bounds();
    app.click(plus.x() + plus.width() / 2, plus.y() + plus.height() / 2).settle();
    var tab = app.state().editors().current().orElseThrow();
    assertThat(tab.file()).isEqualTo(Untitled.path(1));
    assertThat(tab.name()).isEqualTo("Untitled 1");
    app.type("hello").settle();
    app.key("mod-s").settle();
    assertThat(app.state().editors().saveAs().orElseThrow().text()).isEqualTo("untitled-1.txt");
    app.send(new EditorMessage.SaveAsTyped("notes/new.txt")).settle();
    app.key("enter").settle();
    var file = project.resolve("notes/new.txt");
    assertThat(Files.readString(file)).startsWith("hello");
    var saved = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(saved.file()).isEqualTo(file);
    assertThat(saved.dirty()).isFalse();
    assertThat(app.state().editors().saveAs()).isEmpty();
    assertThat(Files.exists(Path.of("Untitled 1"))).isFalse();
  }

  @Test
  void closingAnUntitledDocumentWithTextAsksFirst() {
    var app = opened();
    app.key("mod-n").settle();
    app.type("draft").settle();
    app.key("mod-w").settle();
    assertThat(app.state().editors().asking()).contains(Untitled.path(1));
    app.key("mod-n").settle();
    assertThat(app.state().editors().tabs()).extracting(Tab::file).contains(Untitled.path(2));
  }

  @Test
  void quittingKeepsUntitledTextForTheNextLaunch() throws Exception {
    var app = opened();
    app.key("mod-n").settle();
    app.type("kept").settle();
    app.key("mod-q").settle();

    var next = launch();
    var untitled =
        next.state().editors().tabs().stream()
            .filter(Tab::untitled)
            .map(Tab.Doc.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(untitled.file()).isEqualTo(Untitled.path(1));
    assertThat(untitled.text()).isEqualTo(Rope.of("kept"));
    assertThat(untitled.dirty()).isTrue();
    assertThat(next.state().editors().shown()).contains(Untitled.path(1));
  }

  @Test
  void quittingKeepsTheShellsAndTheNextLaunchStartsThemInTheirFolders() throws Exception {
    assumeTrue(Files.isExecutable(Path.of("/bin/sh")), "no /bin/sh");
    var sub = Files.createDirectories(project.resolve("sub"));
    int closed = closer.asked();
    try (var loop =
        Loop.background(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), () -> {})) {
      loop.send(new FilesMessage.Open(project));
      assertThat(drive(loop, () -> loop.state().folder().root().isPresent())).isTrue();
      loop.send(new TerminalMessage.NewShell());
      assertThat(drive(loop, () -> consoles.running() == 1)).isTrue();
      loop.send(new TerminalMessage.Run("sh", "sleep 60"));
      assertThat(drive(loop, () -> consoles.running() == 2)).isTrue();
      loop.send(new TerminalMessage.Pick(loop.state().terminals().tabs().getFirst().id()));
      loop.send(new WorkspaceMessage.Quit());
      assertThat(drive(loop, () -> closer.asked() > closed)).isTrue();
      closeAll(loop);
    }
    var kept = store.load(Optional.of(project), true).snapshot().orElseThrow();
    assertThat(kept.shells()).containsExactly(Optional.of(project));
    try (var loop =
        Loop.background(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), () -> {})) {
      loop.send(new FilesMessage.Open(project));
      assertThat(drive(loop, () -> loop.state().terminals().tabs().size() == 1)).isTrue();
      var shells = loop.state().terminals();
      assertThat(shells.tabs()).extracting(TermTab::folder).containsExactly(Optional.of(project));
      assertThat(shells.tabs().getFirst().shell()).isTrue();
      assertThat(shells.open()).isTrue();
      assertThat(drive(loop, () -> consoles.running() == 1)).isTrue();
      closeAll(loop);
    }
    assertThat(Files.isDirectory(sub)).isTrue();
  }

  private void closeAll(Loop<Studio, Message> loop) throws InterruptedException {
    for (var t : loop.state().terminals().tabs()) {
      loop.send(new TerminalMessage.Close(t.id()));
    }
    assertThat(drive(loop, () -> consoles.running() == 0)).isTrue();
  }

  /** Frames {@code loop}, fed from the inbox, until {@code done} holds, or a while. */
  private boolean drive(Loop<Studio, Message> loop, BooleanSupplier done)
      throws InterruptedException {
    var deadline = Instant.now().plus(WAIT);
    while (!done.getAsBoolean() && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        loop.send(m);
      }
      loop.frame();
      Thread.sleep(20);
    }
    return done.getAsBoolean();
  }
}
