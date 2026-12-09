package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Look;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeChoice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Lotus Studio end to end, headless, on real files, with every layer as boot wires it: ⌘T opens
 * Select Color Theme, ↓ wears the next theme, Enter keeps it and writes the settings file, Escape
 * puts back what was worn, and a theme file in the themes folder is offered.
 */
class StudioAppTest {

  private Path home;

  @BeforeEach
  void folder() throws IOException {
    home = Files.createTempDirectory("lotus-studio");
  }

  @AfterEach
  void clean() throws IOException {
    try (var walk = Files.walk(home)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Studio, Message> start() {
    return Headless.start(
            StudioApp.program(home, false),
            Size.of(1000, 700),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  @Test
  void enterKeepsTheNextThemeAndWritesTheSettings() throws IOException {
    var app = start().key("mod-t").settle();
    assertThat(app.state().picker()).isPresent();
    assertThat(app.dump()).contains("text \"Follow system\"");
    app.key("down").settle();
    var worn = app.state().settings().theme();
    assertThat(worn).isNotEqualTo(ThemeChoice.AUTO);
    assertThat(Files.exists(home.resolve("settings.properties"))).isFalse();
    app.key("enter").settle();
    assertThat(app.state().picker()).isEmpty();
    assertThat(Files.readString(home.resolve("settings.properties")))
        .isEqualTo("theme=" + worn.print() + "\n");
    assertThat(StudioApp.program(home, false).init().settings().theme()).isEqualTo(worn);
  }

  @Test
  void escapePutsBackWhatWasWorn() {
    var app = start().key("mod-t").settle().key("down").key("down").settle();
    app.key("escape").settle();
    assertThat(app.state().settings().theme()).isEqualTo(ThemeChoice.AUTO);
    assertThat(app.state().look()).isEqualTo(Look.modern(false));
  }

  @Test
  void aThemeFileInTheFolderIsOfferedAndWorn() throws IOException {
    var themes = Files.createDirectories(home.resolve("themes"));
    Files.writeString(
        themes.resolve("night.json"),
        """
        {"name": "Night Owl Test", "type": "dark",
         "colors": {"editor.background": "#011627", "editor.foreground": "#d6deeb"}}
        """);
    var app = start().key("mod-t").settle();
    assertThat(app.dump()).contains("text \"Night Owl Test\"");
    app.type("night").settle().key("enter").settle();
    assertThat(app.state().look().name()).isEqualTo("Night Owl Test");
    assertThat(app.state().settings().theme())
        .isEqualTo(new ThemeChoice.Imported(themes.resolve("night.json").toAbsolutePath()));
  }
}
