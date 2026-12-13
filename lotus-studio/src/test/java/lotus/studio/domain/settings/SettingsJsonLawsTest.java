package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import lotus.api.Platform;
import lotus.studio.domain.theme.ThemeChoice;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of the settings file: what is printed reads back the same, and reading never throws. */
class SettingsJsonLawsTest {

  @Provide
  Arbitrary<String> paths() {
    return Arbitraries.strings()
        .withChars("abc /\\:=#!\"\t é中")
        .ofMinLength(1)
        .ofMaxLength(20)
        .map(s -> "/" + s.strip())
        .filter(s -> s.length() > 1 && !s.endsWith("/") && !s.contains("//"));
  }

  @Provide
  Arbitrary<Settings> settings() {
    var theme =
        Arbitraries.oneOf(
            Arbitraries.just((ThemeChoice) ThemeChoice.AUTO),
            paths().map(p -> (ThemeChoice) new ThemeChoice.Imported(Path.of(p))));
    var folder = paths().map(p -> Optional.of(Path.of(p))).injectNull(0.3);
    var flags = Arbitraries.integers().between(0, 1023);
    var noTabs = Arbitraries.of(Closing.NoTabs.class);
    return Combinators.combine(theme, folder, flags, noTabs)
        .as((t, f, b, n) ->
            new Settings(
                t,
                f == null ? Optional.empty() : f,
                new Saving(
                    (b & 1) != 0,
                    (b & 2) != 0,
                    (b & 4) != 0,
                    (b & 8) != 0,
                    (b & 16) != 0,
                    (b & 32) != 0),
                (b & 64) != 0,
                (b & 128) != 0,
                new Closing((b & 256) != 0, n, (b & 512) != 0)));
  }

  /** Law: {@code apply(s, read(print(t)))} is {@code t} with {@code s}'s folder. */
  @Property
  void readsBackWhatItPrints(@ForAll("settings") Settings s, @ForAll("settings") Settings t) {
    assertThat(SettingsJson.apply(s, SettingsJson.read(SettingsJson.print(t))))
        .isEqualTo(t.folder(s.folder()));
  }

  /** Law: reading never throws, whatever the text. */
  @Property
  void readingNeverThrows(@ForAll String text) {
    assertThat(SettingsJson.read(text)).isNotNull();
  }

  /** Law: the defaults print as an empty object, and the defaults file reads as the defaults. */
  @Example
  void theDefaultsSetNothing() {
    assertThat(SettingsJson.read(SettingsJson.print(Settings.DEFAULT)).values()).isEmpty();
    var defaults = SettingsJson.read(SettingsJson.defaults());
    assertThat(defaults.problems()).isEmpty();
    assertThat(SettingsJson.apply(Settings.DEFAULT, defaults)).isEqualTo(Settings.DEFAULT);
  }

  @Example
  void commentsTrailingCommasAndDottedKeysAreRead() {
    var read =
        SettingsJson.read(
            """
            // mine
            {
              "confirm_quit": true, /* ask */
              "project_panel": { "compact_packages": false, },
              "when_closing_with_no_tabs": "keep_window_open",
              "nope": 1,
            }
            """);
    var s = SettingsJson.apply(Settings.DEFAULT, read);
    assertThat(s.closing().confirmQuit()).isTrue();
    assertThat(s.compactPackages()).isFalse();
    assertThat(s.closing().closesWindow(Platform.LINUX)).isFalse();
    assertThat(read.problems()).containsExactly("Unknown setting nope.");
  }

  @Example
  void theOldPropertiesFileIsRead() throws Exception {
    var p = new Properties();
    p.load(new StringReader("theme=auto\nfolder=/a/b\nsave.trim=true\npanel.nodeModules=true\n"));
    var s = Settings.fromProperties(p);
    assertThat(s.folder()).contains(Path.of("/a/b"));
    assertThat(s.saving().trim()).isTrue();
    assertThat(s.nodeModules()).isTrue();
  }

  @Example
  void noTabsClosesTheWindowOffMacByDefault() {
    assertThat(Closing.DEFAULT.closesWindow(Platform.MAC)).isFalse();
    assertThat(Closing.DEFAULT.closesWindow(Platform.WINDOWS)).isTrue();
  }

  @Property(tries = 200)
  void settingOneKeyKeepsTheOthersAndGivesItsValue(
      @ForAll("homes") String home, @ForAll boolean confirm) {
    var text = "{ \"confirm_quit\": " + confirm + ", \"nope\": 1 }";
    var written = SettingsJson.read(SettingsJson.with(text, "java.home", home));
    assertThat(written.values()).containsEntry("confirm_quit", String.valueOf(confirm));
    assertThat(written.values()).containsEntry("java.home", home);
    var unset = SettingsJson.read(SettingsJson.with(text, "java.home", ""));
    assertThat(unset.values()).doesNotContainKey("java.home");
    assertThat(unset.values()).containsEntry("confirm_quit", String.valueOf(confirm));
  }

  @net.jqwik.api.Provide
  net.jqwik.api.Arbitrary<String> homes() {
    return net.jqwik.api.Arbitraries.strings()
        .withChars("/abcxyz09-_. \\\"")
        .ofMinLength(1)
        .ofMaxLength(20)
        .filter(s -> !s.isBlank() && s.strip().equals(s));
  }
}
