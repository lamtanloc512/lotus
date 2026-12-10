package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.extensions.ExtensionsMessage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Extensions end to end, headless: an extension's folder installs into the Studio's home, Select
 * Color Theme opens with its theme, which is worn while chosen and kept on Enter; the installed
 * list shows it, and removing it takes it out of the list and the folder.
 */
@QuarkusTest
class StudioExtensionsTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path source;

  static final String THEME =
      """
      {
        "name": "Midnight",
        "type": "dark",
        "colors": { "editor.background": "#011627", "editor.foreground": "#d6deeb" },
        "tokenColors": [{ "scope": "comment", "settings": { "foreground": "#637777" } }]
      }
      """;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    source = Files.createTempDirectory("studio-extension").toRealPath();
    Files.createDirectories(source.resolve("themes"));
    Files.writeString(
        source.resolve("package.json"),
        """
        {"name": "midnight", "publisher": "acme", "displayName": "Acme Midnight",
         "version": "1.0.0",
         "contributes": {"themes": [{"label": "Midnight Blue", "uiTheme": "vs-dark",
                                     "path": "./themes/midnight.json"}]}}
        """);
    Files.writeString(source.resolve("themes/midnight.json"), THEME);
  }

  @AfterEach
  void clean() throws IOException {
    delete(source);
    delete(folder.root());
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Test
  void anInstalledThemeJoinsSelectColorThemeAndIsWornWhenKept() {
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle();
    app.send(new ExtensionsMessage.Chosen(Result.ok(Optional.of(source)))).settle();
    assertThat(app.state().notice()).contains("Acme Midnight");
    assertThat(app.state().picker()).isPresent();
    assertThat(app.dump()).contains("Midnight Blue").contains("Acme Midnight");
    app.send(new ThemeMessage.Typed("Midnight Blue")).settle();
    assertThat(app.state().look().name()).isEqualTo("Midnight Blue");
    assertThat(app.state().look().theme().darkMode()).isTrue();
    app.key("enter").settle();
    assertThat(app.state().settings().theme())
        .isInstanceOfSatisfying(
            ThemeChoice.Imported.class, i -> assertThat(i.file()).startsWith(folder.extensions()));
    assertThat(app.state().picker()).isEmpty();
  }

  @Test
  void theInstalledListShowsItAndRemovingTakesItOut() {
    var app =
        Headless.start(programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
            .settle();
    app.send(new ExtensionsMessage.Chosen(Result.ok(Optional.of(source)))).settle();
    app.send(new ThemeMessage.Close()).settle();
    app.send(new ExtensionsMessage.Manage()).settle();
    assertThat(app.state().extensions().orElseThrow().rows())
        .extracting(r -> r.id())
        .containsExactly("acme.midnight");
    app.key("enter").settle();
    assertThat(app.state().extensions().orElseThrow().rows()).isEmpty();
    assertThat(folder.extensions().resolve("acme.midnight-1.0.0")).doesNotExist();
  }
}
