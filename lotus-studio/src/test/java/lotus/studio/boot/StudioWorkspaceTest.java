package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WindowCloser;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Leaving the window and finding it again, end to end, headless, on a real folder: ⌘Q keeps the
 * unsaved files and the window before it closes, and the next launch brings back the tabs, the one
 * shown, the carets and the unsaved text; the app ending without a quit (the container's shutdown)
 * keeps what typing left; the Settings page sets what a save does, and a save trims and ends the
 * text as the settings and the {@code .editorconfig} say.
 */
@QuarkusTest
class StudioWorkspaceTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WindowCloser closer;
  @Inject WorkspaceStore store;
  @Inject Inbox inbox;

  private Path project;
  private Path a;
  private Path b;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    delete(folder.root());
    project = Files.createTempDirectory("studio-workspace").toRealPath();
    a = project.resolve("a.txt");
    b = project.resolve("b.txt");
    Files.writeString(a, "one\ntwo\nthree\n");
    Files.writeString(b, "bee\n");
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

  private Headless<Studio, Message> left() {
    var app =
        launch()
            .send(new FilesMessage.Open(project))
            .settle()
            .send(new EditorMessage.Open(a))
            .settle()
            .send(new EditorMessage.Open(b))
            .settle();
    app.type("X").settle();
    app.send(new EditorMessage.Open(a)).settle();
    app.key("down").key("down").settle();
    return app;
  }

  @Test
  void quittingKeepsTheUnsavedFilesAndTheNextLaunchBringsTheWindowBack() throws IOException {
    var app = left();
    int closed = closer.asked();
    app.key("mod-q").settle();
    assertThat(closer.asked()).isEqualTo(closed + 1);
    assertThat(Files.readString(b)).isEqualTo("bee\n");

    var next = launch();
    var e = next.state().editors();
    assertThat(e.tabs()).extracting(Tab::file).containsExactly(a, b);
    assertThat(e.shown()).contains(a);
    var docA = (Tab.Doc) e.tabs().get(0);
    assertThat(docA.caret().line()).isEqualTo(3);
    var docB = (Tab.Doc) e.tabs().get(1);
    assertThat(docB.text()).isEqualTo(Rope.of("Xbee\n"));
    assertThat(docB.dirty()).isTrue();
    assertThat(next.state().notice()).contains("1 unsaved file is open again");
    assertThat(next.dump()).contains("editor 3:1 \"|three\"");
    try (var kept = Files.list(folder.unsaved())) {
      assertThat(kept.toList()).isEmpty();
    }
  }

  @Test
  void theAppEndingWithoutAQuitKeepsWhatTypingLeft() throws IOException {
    var app = left();
    app.advance(Duration.ofSeconds(2)).settle();
    assertThat(store.remembered()).isPresent();
    store.flush();

    var next = launch();
    var docB = (Tab.Doc) next.state().editors().tab(b).orElseThrow();
    assertThat(docB.text()).isEqualTo(Rope.of("Xbee\n"));
    assertThat(docB.dirty()).isTrue();
  }

  @Test
  void withoutKeepingThemTheFirstQuitAsksAndNothingIsKept() throws IOException {
    var app = launch();
    app.key("mod-comma").settle();
    assertThat(app.state().settingsPage()).isPresent();
    assertThat(app.dump()).contains("Keep unsaved files on quit");
    app.send(new SettingsMessage.Set("session.restore_unsaved_buffers", "false")).settle();
    app.key("escape").settle();
    assertThat(app.state().settingsPage()).isEmpty();
    assertThat(Files.readString(folder.settings())).contains("\"restore_unsaved_buffers\": false");

    app.send(new FilesMessage.Open(project)).settle().send(new EditorMessage.Open(b)).settle();
    app.type("X").settle();
    int closed = closer.asked();
    app.key("mod-q").settle();
    assertThat(closer.asked()).isEqualTo(closed);
    assertThat(app.state().notice()).contains("unsaved changes");
    app.key("mod-q").settle();
    assertThat(closer.asked()).isEqualTo(closed + 1);
    var next = launch();
    assertThat(next.state().editors().tab(b).orElseThrow().dirty()).isFalse();
  }

  @Test
  void aSaveTrimsAndEndsTheTextAsTheSettingsAndTheEditorconfigSay() throws IOException {
    Files.writeString(
        project.resolve(".editorconfig"), "root = true\n[*.txt]\ninsert_final_newline = true\n");
    var c = project.resolve("c.txt");
    Files.writeString(c, "x");
    var app = launch();
    app.send(new SettingsMessage.Set("remove_trailing_whitespace_on_save", "true")).settle();
    app.send(new FilesMessage.Open(project)).settle().send(new EditorMessage.Open(c)).settle();
    app.key("end").type("  ").settle().key("mod-s").settle();
    assertThat(Files.readString(c)).isEqualTo("x\n");
    assertThat(app.state().editors().current().orElseThrow().dirty()).isFalse();
  }

  /**
   * The agent's sessions come back at the next launch: their tabs, the one shown, the transcript as
   * it was left and what was typed and not sent.
   */
  @Test
  void theSessionsAndTheirDraftsComeBackAtTheNextLaunch() throws Exception {
    var app = launch().send(new FilesMessage.Open(project)).settle();
    app.send(new AgentMessage.Show(true)).settle();
    app.send(new AgentMessage.Draft("rename the field")).settle();
    app.send(new AgentMessage.Send()).settle();
    untilSteady(app);
    app = app.send(new AgentMessage.NewSession()).settle();
    app = app.send(new AgentMessage.Draft("and then")).settle();
    int closed = closer.asked();
    app.key("mod-q").settle();
    assertThat(closer.asked()).isEqualTo(closed + 1);

    var next = launch();
    var agent = next.state().agent();
    assertThat(agent.sessions()).extracting(Session::id).containsExactly("s1", "s2");
    assertThat(agent.sessions().getFirst().items()).contains(new Session.User("rename the field"));
    assertThat(agent.sessions().getLast().items()).isEmpty();
    assertThat(agent.current()).isEqualTo(1);
    assertThat(agent.draft()).isEqualTo("and then");
    next.send(new AgentMessage.Select("s1")).settle();
    assertThat(next.state().agent().draft()).isEmpty();
  }

  /**
   * Runs the app until what the performers fired as events has come in and nothing is left to do: a
   * headless host has no reader on the inbox, so the test feeds it, as the window's loop does.
   */
  private void untilSteady(Headless<Studio, Message> app) throws InterruptedException {
    var end = System.nanoTime() + Duration.ofSeconds(20).toNanos();
    while (System.nanoTime() < end) {
      var came = inbox.drain();
      for (var m : came) {
        app.send(m);
      }
      app.settle();
      if (came.isEmpty() && !app.state().agent().busy()) {
        return;
      }
      Thread.sleep(10);
    }
  }
}
