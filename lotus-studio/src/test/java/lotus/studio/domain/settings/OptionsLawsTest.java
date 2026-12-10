package lotus.studio.domain.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Indent;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of {@link Options} and of the controls that make a value one a setting allows: a value
 * held is never its default, so setting the default forgets it; a value set reads back made one the
 * setting allows; setting one key leaves the others; making a value allowed twice is making it
 * once.
 */
class OptionsLawsTest {

  /** The settings kept in {@link Options}: those a value other than the default puts there. */
  private static final List<Setting> KEPT =
      SettingsCatalog.ALL.stream().filter(OptionsLawsTest::inOptions).toList();

  @Provide
  Arbitrary<Setting> settings() {
    return Arbitraries.of(KEPT);
  }

  private static boolean inOptions(Setting s) {
    var other =
        s.control() instanceof Setting.Toggle
            ? String.valueOf(!Boolean.parseBoolean(s.fallback()))
            : s.control() instanceof Setting.Choice c
                ? c.options().stream()
                    .map(Setting.Option::value)
                    .filter(x -> !x.equals(s.fallback()))
                    .findFirst()
                    .orElse(s.fallback())
                : s.control() instanceof Setting.Number n
                    ? String.valueOf(n.min())
                    : s.control() instanceof Setting.Decimal d ? String.valueOf(d.min()) : "x";
    return !s.set(Settings.DEFAULT, other).options().equals(Options.NONE);
  }

  @Provide
  Arbitrary<String> values() {
    return Arbitraries.oneOf(
        Arbitraries.of("true", "false", "0", "1", "4", "1.5", "80, 120", "", "bar", "none"),
        Arbitraries.strings().ofMaxLength(12));
  }

  @Property
  void aValueSetReadsBackAsTheSettingAllowsIt(
      @ForAll("settings") Setting s, @ForAll("values") String v) {
    var o = Options.NONE.with(s.key(), v);
    assertThat(o.text(s.key())).isEqualTo(s.control().normal(v, s.fallback()));
  }

  @Property
  void noValueHeldIsItsDefault(@ForAll("settings") Setting s, @ForAll("values") String v) {
    var o = Options.NONE.with(s.key(), v);
    assertThat(o.values().get(s.key())).isNotEqualTo(s.fallback());
    assertThat(o.with(s.key(), s.fallback())).isEqualTo(Options.NONE);
  }

  @Property
  void settingOneKeyLeavesTheOthers(
      @ForAll("settings") Setting a, @ForAll("settings") Setting b, @ForAll("values") String v) {
    if (a.key().equals(b.key())) {
      return;
    }
    var before = Options.NONE.with(b.key(), v);
    assertThat(before.with(a.key(), v).text(b.key())).isEqualTo(before.text(b.key()));
  }

  @Property
  void makingAValueAllowedIsIdempotent(@ForAll("settings") Setting s, @ForAll("values") String v) {
    var once = s.control().normal(v, s.fallback());
    assertThat(s.control().normal(once, s.fallback())).isEqualTo(once);
  }

  @Example
  void theIndentOfNewFilesFollowsTabSizeAndHardTabs() {
    assertThat(Settings.DEFAULT.indent()).isEqualTo(Indent.spaces(4));
    assertThat(Settings.DEFAULT.option("tab_size", "2").indent()).isEqualTo(Indent.spaces(2));
    assertThat(Settings.DEFAULT.option("hard_tabs", "true").indent()).isEqualTo(Indent.TABS);
  }

  @Example
  void aProjectMaySetOnlyTheSettingsLotuspadKeepsPerProject() {
    assertThat(Layer.PER_PROJECT).contains("soft_wrap", "ui_font_family", "search.regex");
    assertThat(Layer.PER_PROJECT).doesNotContain("tab_size", "ui_font_size", "autosave");
  }
}
