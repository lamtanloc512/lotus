package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import lotus.studio.domain.theme.ThemeChoice;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The catalog's laws: unique keys, defaults allowed and held, set then read, one at a time. */
class SettingsCatalogLawsTest {

  @Provide
  Arbitrary<Setting> settings() {
    return Arbitraries.of(SettingsCatalog.ALL);
  }

  @Provide
  Arbitrary<String> values() {
    var allowed = new HashSet<String>();
    for (var s : SettingsCatalog.ALL) {
      allowed.add(s.fallback());
      if (s.control() instanceof Setting.Choice c) {
        c.options().forEach(o -> allowed.add(o.value()));
      }
    }
    allowed.add("true");
    allowed.add("false");
    return Arbitraries.oneOf(Arbitraries.of(List.copyOf(allowed)), Arbitraries.strings());
  }

  @Provide
  Arbitrary<Settings> base() {
    return Arbitraries.integers()
        .between(0, 255)
        .map(b ->
            new Settings(
                ThemeChoice.AUTO,
                Optional.empty(),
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

  @Example
  void keysAreUnique() {
    var keys = SettingsCatalog.ALL.stream().map(Setting::key).toList();
    assertThat(new HashSet<>(keys)).hasSameSizeAs(keys);
  }

  /** Law: every default is a value its setting allows, and the default settings hold it. */
  @Property
  void defaultsAreAllowedAndHeld(@ForAll("settings") Setting s) {
    assertThat(s.control().normal(s.fallback(), "?")).isEqualTo(s.fallback());
    assertThat(s.value(Settings.DEFAULT)).isEqualTo(s.fallback());
  }

  /** Law: setting a value and reading it back gives the value made one it allows. */
  @Property
  void readsBackWhatWasSet(
      @ForAll("settings") Setting s, @ForAll("values") String v, @ForAll("base") Settings base) {
    var normal = s.control().normal(v, s.value(base));
    assertThat(s.value(s.set(base, v))).isEqualTo(normal);
  }

  /** Law: setting one changes no other. */
  @Property
  void settingOneChangesNoOther(
      @ForAll("settings") Setting s, @ForAll("values") String v, @ForAll("base") Settings base) {
    var after = s.set(base, v);
    for (var other : SettingsCatalog.ALL) {
      if (!other.key().equals(s.key())) {
        assertThat(other.value(after)).as(other.key()).isEqualTo(other.value(base));
      }
    }
  }

  @Example
  void searchFindsByWordsAndAnUnknownKeyChangesNothing() {
    assertThat(SettingsCatalog.search("trailing whitespace"))
        .extracting(Setting::key)
        .containsExactly("remove_trailing_whitespace_on_save");
    assertThat(SettingsCatalog.search("  ")).isEmpty();
    assertThat(SettingsCatalog.set(Settings.DEFAULT, "nope", "true")).isEqualTo(Settings.DEFAULT);
  }
}
