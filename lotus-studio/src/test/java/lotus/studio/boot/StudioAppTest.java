package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Comparator;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Look;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Lotus Studio end to end, headless, on real files, with the beans the container finds as the app
 * gets them ({@code lotus.studio.home} is {@code target/studio-test-home}): ⌘T opens Select Color
 * Theme, ↓ wears the next theme, Enter keeps it and writes the settings file, Escape puts back what
 * was worn, and a theme file in the themes folder is offered.
 */
@QuarkusTest
class StudioAppTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  @BeforeEach
  void empty() throws IOException {
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  @Test
  void enterKeepsTheNextThemeAndWritesTheSettings() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle();
    assertThat(app.state().picker()).isPresent();
    assertThat(app.dump()).contains("text \"Follow system\"");
    app.key("down").settle();
    var worn = app.state().settings().theme();
    assertThat(worn).isNotEqualTo(ThemeChoice.AUTO);
    assertThat(Files.exists(folder.settings())).isFalse();
    app.key("enter").settle();
    assertThat(app.state().picker()).isEmpty();
    assertThat(Files.readString(folder.settings())).contains("\"theme\": \"" + worn.print() + "\"");
    assertThat(programs.get().init().settings().theme()).isEqualTo(worn);
  }

  @Test
  void escapePutsBackWhatWasWorn() {
    var app = start().key("mod-k").key("mod-t").settle().key("down").key("down").settle();
    app.key("escape").settle();
    assertThat(app.state().settings().theme()).isEqualTo(ThemeChoice.AUTO);
    assertThat(app.state().look()).isEqualTo(Look.modern(false));
  }

  @Test
  void aThemeFileInTheFolderIsOfferedAndWorn() throws IOException {
    var themes = Files.createDirectories(folder.themes());
    Files.writeString(
        themes.resolve("night.json"),
        """
        {"name": "Night Owl Test", "type": "dark",
         "colors": {"editor.background": "#011627", "editor.foreground": "#d6deeb"}}
        """);
    var app = start().key("mod-k").key("mod-t").settle();
    assertThat(app.dump()).contains("text \"Night Owl Test\"");
    app.type("night").settle().key("enter").settle();
    assertThat(app.state().look().name()).isEqualTo("Night Owl Test");
    assertThat(app.state().settings().theme())
        .isEqualTo(new ThemeChoice.Imported(themes.resolve("night.json").toAbsolutePath()));
  }

  @Test
  void theSettingsFileOpensInATabAndTheDefaultsBesideIt() throws IOException {
    var app = start().key("mod-comma").settle();
    app.clickOn("Edit in settings.json").settle();
    assertThat(app.state().settingsPage()).isEmpty();
    assertThat(app.state().editors().shown()).contains(folder.settings());
    assertThat(Files.readString(folder.settings())).contains("{}");
    app.key("mod-comma").settle().clickOn("Defaults").settle();
    assertThat(app.state().editors().shown()).contains(folder.defaults());
    assertThat(Files.readString(folder.defaults())).contains("\"confirm_quit\": false");
  }
}
