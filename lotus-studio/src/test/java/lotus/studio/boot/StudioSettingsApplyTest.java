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
import lotus.api.Position;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Interaction;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.CommandsRules;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.terminal.TerminalMessage;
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

  @Test
  void searchAndFilesFollowTheirSettings() throws IOException {
    var app = open();
    app.send(new QuickOpenMessage.Show()).settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(found(app)).contains(project.resolve("trace.log"));
    app.send(new QuickOpenMessage.Close()).settle();
    set(app, "file_scan_exclusions", "*.log");
    app.advance(Duration.ofSeconds(1)).settle();
    app.send(new QuickOpenMessage.Show()).settle().advance(Duration.ofSeconds(1)).settle();
    assertThat(found(app))
        .contains(project.resolve("b.txt"))
        .doesNotContain(project.resolve("trace.log"));
    app.send(new QuickOpenMessage.Close()).settle();

    var b = project.resolve("b.txt");
    Files.writeString(b, "alpha beta\n");
    app.send(new EditorMessage.Open(b)).settle();
    app.send(new EditorMessage.Caret(b, new Position(1, 8, 7, 0, 7))).settle();
    app.send(new FindMessage.Show(false)).settle();
    assertThat(app.state().find().bar().find().text()).isEmpty();
    app.send(new FindMessage.Close()).settle();
    set(app, "seed_search_query_from_cursor", "always");
    app.send(new EditorMessage.Caret(b, new Position(1, 8, 7, 0, 7))).settle();
    app.send(new FindMessage.Show(false)).settle();
    assertThat(app.state().find().bar().find().text()).isEqualTo("beta");
    app.send(new FindMessage.Close()).settle();

    app.send(new EditorMessage.Caret(b, new Position(1, 1, 5, 5, 0))).settle();
    assertThat(app.dump()).contains("5 chars");
    set(app, "line_indicator_format", "short");
    assertThat(app.dump()).doesNotContain("5 chars");

    app.send(new CommandsMessage.Show()).settle();
    var first = CommandsRules.rows(app.state()).getFirst().id();
    app.send(new CommandsMessage.Typed("Toggle Minimap")).settle();
    var ran = CommandsRules.rows(app.state()).getFirst().id();
    app.send(new CommandsMessage.Confirm()).settle();
    app.send(new CommandsMessage.Show()).settle();
    assertThat(CommandsRules.rows(app.state()).getFirst().id()).isEqualTo(ran);
    app.send(new CommandsMessage.Close()).settle();
    set(app, "command_palette.use_command_history", "false");
    app.send(new CommandsMessage.Show()).settle();
    assertThat(CommandsRules.rows(app.state()).getFirst().id()).isEqualTo(first);
  }

  private static List<Path> found(Headless<Studio, Message> app) {
    return app.state().quickOpen().finder().orElseThrow().found();
  }

  @Test
  void tabsAndPreviewTabsFollowTheirSettings() {
    var app = open();
    var a = project.resolve("A.md");
    var b = project.resolve("b.txt");
    var log = project.resolve("trace.log");
    app.send(new FilesMessage.Select(a)).settle();
    assertThat(app.state().editors().previewing(a)).isTrue();
    app.send(new FilesMessage.Select(b)).settle();
    assertThat(app.state().editors().tabs()).extracting(t -> t.file()).containsExactly(b);
    app.send(new EditorMessage.Keep(b)).settle();
    app.send(new FilesMessage.Select(a)).settle();
    assertThat(app.state().editors().tabs()).extracting(t -> t.file()).containsExactly(b, a);
    assertThat(app.dump()).contains("text \"A.md\"");

    set(app, "preview_tabs.enabled", "false");
    app.send(new FilesMessage.Select(log)).settle();
    assertThat(app.state().editors().tabs()).hasSize(3);
    assertThat(app.state().editors().previewing(log)).isFalse();

    set(app, "tabs.activate_on_close", "left_neighbour");
    app.send(new EditorMessage.Show(a)).settle();
    app.send(new EditorMessage.Close(a)).settle();
    assertThat(app.state().editors().shown()).contains(b);

    set(app, "max_tabs", "1");
    app.send(new EditorMessage.Open(a)).settle();
    assertThat(app.state().editors().tabs()).extracting(t -> t.file()).containsExactly(a);

    int before = app.dump().split("onPress=CloseIn", -1).length;
    set(app, "tabs.show_close_button", "hidden");
    assertThat(app.dump().split("onPress=CloseIn", -1).length).isLessThan(before);
    set(app, "tab_bar.show", "false");
    assertThat(app.dump()).doesNotContain("key=TabKey[");
  }

  @Test
  void panesShowTheFocusedOneAsTheSettingsSay() {
    var app = open();
    app.send(new EditorMessage.Open(project.resolve("b.txt"))).settle();
    set(app, "active_pane_modifiers.inactive_opacity", "0.5");
    set(app, "active_pane_modifiers.border_size", "2");
    app.key("mod-backslash").settle();
    assertThat(app.state().editors().panes().split()).isTrue();
    assertThat(app.dump()).contains(" opacity=0.5").contains(" border=2 ");
  }

  @Test
  void theTerminalPanelShowsWhatItsSettingsSay() {
    var app = open();
    set(app, "terminal.default_height", "333");
    app.send(new TerminalMessage.Run("Build Things", "true")).settle();
    app.advance(Duration.ofSeconds(1)).settle();
    for (var m : inbox.drain()) {
      app.send(m);
    }
    app.settle();
    assertThat(app.state().terminals().height()).isEqualTo(333);
    assertThat(app.dump()).doesNotContain("text \"1\" ");
    set(app, "terminal.show_count_badge", "true");
    assertThat(app.dump()).contains("text \"1\" ");
    long titles = app.dump().lines().filter(l -> l.contains("text \"Build Things\"")).count();
    set(app, "terminal.toolbar.breadcrumbs", "true");
    assertThat(app.dump().lines().filter(l -> l.contains("text \"Build Things\"")).count())
        .isEqualTo(titles + 1);
  }

  private static Interaction.EditorView editor(Headless<Studio, Message> app) {
    return app.overlay().editors().values().iterator().next();
  }

  @Test
  void theSelectionsTextIsMarkedElsewhereWithItsSetting() throws IOException {
    var file = project.resolve("words.txt");
    Files.writeString(file, "foo bar foo bar foo\n");
    var app = open();
    app.send(new EditorMessage.Open(file)).settle();
    app.send(new EditorMessage.Caret(file, new Position(1, 4, 3, 3))).settle();
    assertThat(editor(app).marks()).hasSize(2);
    set(app, "selection_highlight", "false");
    assertThat(editor(app).marks()).isEmpty();
  }

  @Test
  void newFilesAndSavesEndLinesAsTheSettingSays() throws IOException {
    var app = open();
    set(app, "line_ending", "prefer_crlf");
    app.send(new EditorMessage.New()).settle();
    assertThat(((Tab.Doc) app.state().editors().current().orElseThrow()).eol()).isEqualTo("\r\n");
    set(app, "line_ending", "prefer_lf");
    app.send(new EditorMessage.New()).settle();
    assertThat(((Tab.Doc) app.state().editors().current().orElseThrow()).eol()).isEqualTo("\n");
    var file = project.resolve("b.txt");
    app.send(new EditorMessage.Open(file)).settle();
    set(app, "line_ending", "enforce_crlf");
    app.type("a").key("mod-s").settle();
    app.advance(Duration.ofSeconds(1)).settle();
    assertThat(Files.readString(file)).isEqualTo("ab\r\n");
  }

  @Test
  void aMarkdownFileOpensWithItsPreviewWithItsSetting() {
    var app = open();
    app.send(new EditorMessage.Open(project.resolve("A.md"))).settle();
    assertThat(app.state().preview().source()).isEmpty();
    app.send(new EditorMessage.Close(project.resolve("A.md"))).settle();
    set(app, "markdown_preview.open_markdown_files_in_preview", "true");
    app.send(new EditorMessage.Open(project.resolve("b.txt"))).settle();
    assertThat(app.state().preview().source()).isEmpty();
    app.send(new EditorMessage.Open(project.resolve("A.md"))).settle();
    assertThat(app.state().preview().source()).contains(project.resolve("A.md"));
  }
}
