package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.workspace.WorkspaceStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Settings page's sections end to end, headless: each section lists what Lotuspad's does, and a
 * setting set there applies at once and is written to {@code settings.json}: Appearance's themes
 * and UI font size, the Keymap's list of commands, the Editor's indent, line numbers and closing
 * brackets, the Terminal's Option as Meta and scrollback, and the other sections' settings.
 */
@QuarkusTest
class StudioSettingsSectionsTest {

  private static final Duration WAIT = Duration.ofSeconds(15);

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject WorkspaceStore store;
  @Inject Inbox inbox;

  private Path project;

  @BeforeEach
  void make() throws IOException {
    store.flush();
    delete(home.root());
    project = Files.createTempDirectory("studio-sections").toRealPath();
    Files.writeString(project.resolve("a.txt"), "one\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    store.flush();
    delete(project);
    delete(home.root());
  }

  @Test
  void appearanceWearsAThemeAndSizesTheWorkbench() throws Exception {
    var app = at(Setting.Section.APPEARANCE);
    assertThat(app.dump()).contains("Follow system", "Import VS Code theme…", "Install Extension…");
    assertThat(app.dump()).contains("Install from Folder…", "Find Themes on Open VSX…");
    app.clickOn("Dark Modern").settle();
    assertThat(app.state().settings().theme()).isEqualTo(new ThemeChoice.Bundled("dark-modern"));
    assertThat(app.state().look().theme().darkMode()).isTrue();
    app.send(new SettingsMessage.Set("ui_font_size", "16")).settle();
    assertThat(app.state().look().theme().textScale()).isEqualTo(16 / 14f);
    assertThat(saved(app, "\"ui_font_size\": 16")).isTrue();
    assertThat(Files.readString(home.settings())).contains("\"theme\": \"dark-modern\"");
  }

  @Test
  void keymapListsEveryCommandWithItsKeys() throws Exception {
    var app = at(Setting.Section.KEYMAP);
    var dump = app.dump();
    assertThat(dump).contains("Open Keymap File", "Default Key Bindings", "Key bindings");
    assertThat(dump).contains("File: Save", "file.save", "⌘S");
  }

  @Test
  void editorSettingsTakeEffectInTheEditor() throws Exception {
    var app = at(Setting.Section.EDITOR);
    assertThat(app.dump()).contains("Tab size", "Indent with tabs", "Close brackets and quotes");
    app.send(new SettingsMessage.Set("tab_size", "2")).settle();
    app.send(new SettingsMessage.Close()).settle();
    app.send(new EditorMessage.New()).settle();
    var doc = (Tab.Doc) app.state().editors().current().orElseThrow();
    assertThat(doc.indent().unit()).isEqualTo("  ");
    app.send(new SettingsMessage.Set("hard_tabs", "true")).settle();
    app.send(new EditorMessage.New()).settle();
    assertThat(((Tab.Doc) app.state().editors().current().orElseThrow()).indent().tabs()).isTrue();
    app.send(new SettingsMessage.Set("use_autoclose", "false")).settle();
    app.send(new SettingsMessage.Set("gutter.line_numbers", "false")).settle();
    assertThat(app.state().inUse().options().bool("use_autoclose")).isFalse();
    assertThat(saved(app, "\"line_numbers\": false")).isTrue();
    assertThat(Files.readString(home.settings()))
        .contains("\"tab_size\": 2", "\"hard_tabs\": true");
  }

  @Test
  void terminalSettingsApplyToTheTerminal() throws Exception {
    var app = at(Setting.Section.TERMINAL);
    assertThat(app.dump()).contains("Scrollback", "Option as Meta", "Let terminal programs copy");
    boolean was = app.state().inUse().options().bool("terminal.option_as_meta");
    app.send(new SettingsMessage.Set("terminal.option_as_meta", String.valueOf(!was))).settle();
    assertThat(app.state().inUse().options().bool("terminal.option_as_meta")).isEqualTo(!was);
    app.send(new SettingsMessage.Set("terminal.max_scroll_history_lines", "20000")).settle();
    assertThat(app.state().inUse().options().integer("terminal.max_scroll_history_lines"))
        .isEqualTo(20_000)
        .isNotEqualTo(TerminalRules.SCROLLBACK);
    assertThat(saved(app, "\"max_scroll_history_lines\": 20000")).isTrue();
  }

  @Test
  void theOtherSectionsListAndKeepTheirSettings() throws Exception {
    var app = at(Setting.Section.SEARCH);
    assertThat(app.dump()).contains("Match case", "Smart case", "Excluded files");
    app.send(new SettingsMessage.Pick(Setting.Section.WINDOW)).settle();
    assertThat(app.dump()).contains("Status bar", "Caret position");
    app.send(new SettingsMessage.Set("status_bar.active_language_button", "false")).settle();
    app.send(new SettingsMessage.Pick(Setting.Section.PANELS)).settle();
    assertThat(app.dump()).contains("Project panel", "Hide hidden files");
    app.send(new SettingsMessage.Pick(Setting.Section.GIT)).settle();
    assertThat(app.dump()).contains("Commit message", "Turn git off");
    app.send(new SettingsMessage.Set("git.inline_blame.show_commit_summary", "false")).settle();
    assertThat(saved(app, "\"show_commit_summary\": false")).isTrue();
    assertThat(Files.readString(home.settings())).contains("\"active_language_button\": false");
  }

  private Headless<Studio, Message> at(Setting.Section section) throws Exception {
    var app =
        Headless.start(programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
            .settle();
    app.send(new FilesMessage.Open(project)).settle();
    app.send(new SettingsMessage.ShowAt(section)).settle();
    await(app, a -> a.state().settingsPage().isPresent());
    return app;
  }

  private boolean saved(Headless<Studio, Message> app, String text) throws Exception {
    return await(
        app,
        a -> {
          try {
            return Files.exists(home.settings())
                && Files.readString(home.settings()).contains(text);
          } catch (IOException e) {
            return false;
          }
        });
  }

  private boolean await(Headless<Studio, Message> app, Predicate<Headless<Studio, Message>> done)
      throws InterruptedException {
    var deadline = Instant.now().plus(WAIT);
    while (!done.test(app) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(50);
    }
    return done.test(app);
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }
}
