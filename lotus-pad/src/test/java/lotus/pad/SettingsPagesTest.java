package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Theme;
import net.jqwik.api.Example;

/** The Settings dialog's pages, its search, and its fields that set only on Return. */
class SettingsPagesTest {

  private static Headless<Pad.Model, Pad.Msg> app() throws IOException {
    var root = Files.createTempDirectory("pages");
    return Headless.start(
            Lotuspad.program(root, Theme.light()),
            Size.of(1300, 900),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Settings.Show(Settings.Section.GENERAL))
        .settle();
  }

  @Example
  void everyPageIsListedAndOpens() throws IOException {
    var app = app();
    for (var s : Settings.Section.values()) {
      assertThat(app.dump()).contains("text \"" + s.title + "\"");
      app.send(new Settings.Pick(s)).settle();
      assertThat(((Settings.Open) app.state().harness().dialog().orElseThrow()).section())
          .isEqualTo(s);
    }
  }

  @Example
  void theSearchListsWhatItFindsAcrossPagesAndEscapeEndsIt() throws IOException {
    var app = app();
    app.send(new Settings.Search("line numbers")).settle();
    assertThat(app.dump())
        .contains("text \"Search\"")
        .contains("text \"Line numbers\"")
        .contains("text \"Editor \u203a Gutter\"");
    app.send(new Settings.Search("nothing like this at all")).settle();
    assertThat(app.dump()).contains("No setting matches");
    app.send(new Settings.Pick(Settings.Section.TERMINAL)).settle();
    assertThat(((Settings.Open) app.state().harness().dialog().orElseThrow()).query()).isEmpty();
  }

  @Example
  void aSwitchSetsAtOnceAndAFieldOnReturn() throws IOException {
    var app = app();
    app.send(new Settings.Pick(Settings.Section.EDITOR))
        .send(new Settings.Set("gutter.line_numbers", "false"))
        .settle();
    assertThat(app.state().prefs().lineNumbers()).isFalse();
    app.send(new Settings.Pick(Settings.Section.APPEARANCE))
        .send(new Settings.Typed("buffer_font_size", "1"))
        .settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(Prefs.DEFAULT.codeSize());
    app.send(new Settings.Typed("buffer_font_size", "18"))
        .send(new Settings.Commit("buffer_font_size"))
        .settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(18);
    app.send(new Settings.Typed("buffer_font_size", "500"))
        .send(new Settings.Commit("buffer_font_size"))
        .settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(32);
    app.send(new Settings.ResetAll()).settle();
    assertThat(app.state().prefs().codeSize()).isEqualTo(Prefs.DEFAULT.codeSize());
    assertThat(app.state().prefs().lineNumbers()).isTrue();
  }

  @Example
  void theKeymapPageListsCommandsWithTheirKeys() throws IOException {
    var app = app();
    app.send(new Settings.Pick(Settings.Section.KEYMAP)).settle();
    assertThat(app.dump())
        .contains("text \"Open Keymap File\"")
        .contains("text \"Default Key Bindings\"")
        .contains("app.settings");
  }
}
