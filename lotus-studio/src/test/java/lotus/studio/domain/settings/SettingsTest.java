package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringReader;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import lotus.studio.domain.theme.ThemeChoice;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The settings file's law: what is printed reads back the same, whatever the paths hold. */
class SettingsTest {

  @Provide
  Arbitrary<String> paths() {
    return Arbitraries.strings()
        .withChars("abc /\\:=#! \té中")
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
    var flags = Arbitraries.integers().between(0, 255);
    return Combinators.combine(theme, folder, flags)
        .as((t, f, b) ->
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
                (b & 128) != 0));
  }

  /** Law: {@code parse(s.print())} is {@code s}. */
  @Property
  void readsBackWhatItPrints(@ForAll("settings") Settings s) throws Exception {
    var p = new Properties();
    p.load(new StringReader(s.print()));
    assertThat(Settings.parse(p)).isEqualTo(s);
  }
}
