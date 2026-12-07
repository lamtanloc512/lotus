package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The catalog's keys are unique, its defaults allowed, and each setting reads back what it was set
 * to alone.
 */
class SettingsCatalogLawsTest {

  @Provide
  Arbitrary<Setting> settings() {
    return Arbitraries.of(SettingsCatalog.ALL);
  }

  /** Values a setting may be given: some it allows, some it does not. */
  @Provide
  Arbitrary<String> values() {
    return Arbitraries.oneOf(
        Arbitraries.of(
            "true",
            "false",
            "TRUE",
            "0",
            "1",
            "-5",
            "7",
            "16",
            "99999",
            "2.5",
            "none",
            "all",
            "bar",
            "block",
            "",
            " ",
            "NaN",
            "Infinity",
            "always",
            "never"),
        Arbitraries.strings().ofMaxLength(12));
  }

  @Example
  void keysAreUniqueAndEveryDefaultIsAllowed() {
    var keys = new HashSet<String>();
    for (var s : SettingsCatalog.ALL) {
      assertThat(keys.add(s.key())).as(s.key()).isTrue();
      assertThat(s.normal(s.fallback())).as(s.key()).isEqualTo(s.fallback());
      assertThat(s.value(Prefs.DEFAULT)).as(s.key()).isEqualTo(s.fallback());
    }
  }

  @Property(tries = 1000)
  void aSettingReadsBackWhatItWasSetToMadeAllowed(
      @ForAll("settings") Setting s, @ForAll("values") String value) {
    var set = s.set(Prefs.DEFAULT, value);
    assertThat(s.value(set)).isEqualTo(s.normal(value));
    assertThat(s.normal(s.normal(value))).isEqualTo(s.normal(value));
  }

  @Property(tries = 1000)
  void settingOneChangesNoOther(@ForAll("settings") Setting s, @ForAll("values") String value) {
    var set = s.set(Prefs.DEFAULT, value);
    for (var other : SettingsCatalog.ALL) {
      if (other != s && !coupled(s, other)) {
        assertThat(other.value(set))
            .as(s.key() + " moved " + other.key())
            .isEqualTo(other.fallback());
      }
    }
  }

  /** Tab size and hard tabs are one field, the indent: with tabs on, the size is the tab's. */
  private static boolean coupled(Setting a, Setting b) {
    var pair = List.of("tab_size", "hard_tabs");
    return pair.contains(a.key()) && pair.contains(b.key());
  }

  @Property(tries = 300)
  void theProjectWinsOverTheUserAndTheUserOverTheDefault(
      @ForAll("settings") Setting s,
      @ForAll("values") String user,
      @ForAll("values") String project) {
    if (s.typed()) {
      return;
    }
    var only = Options.NONE.with(s.key(), user);
    assertThat(only.text(s.key())).isEqualTo(s.normal(user));
    var both = only.project(Map.of(s.key(), project));
    assertThat(both.text(s.key())).isEqualTo(s.normal(project));
    assertThat(Options.NONE.with(s.key(), s.fallback()).user()).doesNotContainKey(s.key());
  }

  @Property(tries = 300)
  void printThenParseKeepsEverySetting(
      @ForAll("settings") Setting s, @ForAll("values") String value) {
    var set = s.set(Prefs.DEFAULT, value);
    assertThat(s.value(Prefs.parse(set.print()))).isEqualTo(s.value(set));
  }

  @Example
  void searchFindsBySeveralWordsAndByKey() {
    assertThat(SettingsCatalog.search("line numbers"))
        .extracting(Setting::key)
        .contains("gutter.line_numbers");
    assertThat(SettingsCatalog.search("buffer_font_size"))
        .extracting(Setting::key)
        .containsExactly("buffer_font_size");
    assertThat(SettingsCatalog.search("   ")).isEmpty();
    assertThat(SettingsCatalog.search("zzz no such thing")).isEmpty();
  }
}
