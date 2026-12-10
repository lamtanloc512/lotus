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
import java.util.List;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The settings that change how the workbench behaves, end to end, headless, on a real folder: each
 * group set from the Settings page takes effect as Lotuspad's does.
 */
@QuarkusTest
class StudioSettingsApplyTest {

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WorkspaceStore store;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    if (Files.exists(home.root())) {
      delete(home.root());
    }
    project = Files.createTempDirectory("studio-apply").toRealPath();
    var pkg = Files.createDirectories(project.resolve("src/deep"));
    Files.writeString(pkg.resolve("Inner.java"), "class Inner {}\n");
    Files.writeString(project.resolve("b.txt"), "b\n");
    Files.writeString(project.resolve("A.md"), "# a\n");
    Files.writeString(project.resolve(".env"), "SECRET=1\n");
    Files.writeString(project.resolve("trace.log"), "log\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    delete(project);
    if (Files.exists(home.root())) {
      delete(home.root());
    }
  }

  private static void delete(Path dir) throws IOException {
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Studio, Message> open() {
    return Headless.start(
            programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .advance(Duration.ofSeconds(1))
        .settle();
  }

  private Headless<Studio, Message> set(Headless<Studio, Message> app, String key, String value) {
    return app.send(new SettingsMessage.Set(key, value)).settle();
  }

  /** The names of the panel's rows below the project's own, in order. */
  private static List<String> names(Headless<Studio, Message> app) {
    return app.state().folder().rows().stream()
        .filter(r -> !r.project())
        .map(r -> r.label())
        .toList();
  }

  @Test
  void theProjectPanelShowsAsItsSettingsSay() {
    var app = open();
    assertThat(names(app)).containsExactly("src", "A.md", "b.txt", "trace.log");
    set(app, "project_panel.hide_hidden", "false");
    assertThat(names(app)).containsExactly("src", ".env", "A.md", "b.txt", "trace.log");
    set(app, "project_panel.sort_mode", "files_first");
    assertThat(names(app)).containsExactly(".env", "A.md", "b.txt", "trace.log", "src");
    set(app, "file_scan_exclusions", "*.log");
    assertThat(names(app)).containsExactly(".env", "A.md", "b.txt", "src");
    set(app, "project_panel.file_icons", "false");
    set(app, "project_panel.bold_folder_labels", "true");
    set(app, "project_panel.indent_size", "24");
    set(app, "project_panel.indent_guides.show", "never");
    assertThat(app.dump()).contains("text \"A.md\"");
  }

  @Test
  void theProjectPanelRevealsTheShownFile() {
    var app = open();
    var inner = project.resolve("src/deep/Inner.java");
    app.send(new EditorMessage.Open(inner)).settle();
    assertThat(app.state().folder().open()).doesNotContain(project.resolve("src/deep"));
    set(app, "project_panel.auto_reveal_entries", "true");
    app.send(new EditorMessage.Open(project.resolve("b.txt"))).settle();
    app.send(new EditorMessage.Open(inner)).settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(app.state().folder().open())
        .contains(project.resolve("src"), project.resolve("src/deep"));
    assertThat(names(app)).contains("Inner.java");
  }
}
