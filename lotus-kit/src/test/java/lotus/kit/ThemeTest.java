package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Color;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import org.assertj.core.api.Assertions;

/**
 * The token laws auvyx-kits checks in tools/check.mjs: every word keeps 4.5:1 on its ground, light
 * and dark.
 */
class ThemeTest {

  record Pair(String name, Color text, Color ground) {}

  static List<Pair> textPairs(Theme t) {
    var status = Colors.over(t.statusBar(), t.background());
    return List.of(
        new Pair("foreground on background", t.foreground(), t.background()),
        new Pair("card text on card", t.cardForeground(), t.card()),
        new Pair("muted text on background", t.mutedForeground(), t.background()),
        new Pair("muted text on card", t.mutedForeground(), t.card()),
        new Pair("muted text on muted", t.mutedForeground(), t.muted()),
        new Pair("primary text on primary", t.primaryForeground(), t.primary()),
        new Pair("secondary text on secondary", t.secondaryForeground(), t.secondary()),
        new Pair("accent text on accent", t.accentForeground(), t.accent()),
        new Pair("success on background", t.success(), t.background()),
        new Pair("warning on background", t.warning(), t.background()),
        new Pair("destructive on background", t.destructive(), t.background()),
        new Pair("info on background", t.info(), t.background()),
        new Pair(
            "selected text on selected",
            t.selectedForeground(),
            Colors.over(t.selected(), t.muted())),
        new Pair("text on status bar", t.foreground(), status),
        new Pair("muted text on status bar", t.mutedForeground(), status),
        new Pair(
            "selected text on a status bar toggle",
            t.selectedForeground(),
            Colors.over(t.selected(), status)),
        new Pair("success on status bar", t.success(), status),
        new Pair("warning on status bar", t.warning(), status),
        new Pair("destructive on status bar", t.destructive(), status),
        new Pair("info on status bar", t.info(), status));
  }

  @Example
  void everyTextPairKeepsFourAndAHalfToOneInBothLotusThemes() {
    for (var theme : List.of(Theme.light(), Theme.dark())) {
      for (var pair : textPairs(theme)) {
        assertThat(contrast(pair.text(), pair.ground()))
            .as("%s (%s)", pair.name(), theme.darkMode() ? "dark" : "light")
            .isGreaterThanOrEqualTo(4.5);
      }
    }
  }

  @Example
  void spacingAndRadiusSteps() {
    var t = Theme.light();
    assertThat(t.space(9)).isCloseTo(32f, Assertions.within(0.001f));
    assertThat(new float[] {t.radiusSm(), t.radiusMd(), t.radiusLg(), t.radiusXl(), t.radius2xl()})
        .containsExactly(4, 6, 10, 10, 16);
  }

  @Property
  void radiusStepsNeverGoNegative(@ForAll @IntRange(max = 40) int radius) {
    var t = Theme.light();
    var r =
        new Theme(
            false,
            t.background(),
            t.foreground(),
            t.card(),
            t.cardForeground(),
            t.muted(),
            t.mutedForeground(),
            t.accent(),
            t.accentForeground(),
            t.primary(),
            t.primaryForeground(),
            t.secondary(),
            t.secondaryForeground(),
            t.border(),
            t.input(),
            t.ring(),
            t.success(),
            t.warning(),
            t.destructive(),
            t.info(),
            t.selected(),
            t.selectedForeground(),
            t.fieldBackground(),
            t.fieldBorder(),
            t.statusBar(),
            radius,
            t.spacing(),
            t.fonts());
    assertThat(r.radiusSm()).isBetween(0f, (float) radius);
    assertThat(r.radiusMd()).isBetween(r.radiusSm(), (float) radius);
    assertThat(r.radius2xl()).isGreaterThan(r.radiusXl());
  }

  @Example
  void theNineFontFilesAreBundled() {
    var files = AuvyxFonts.load();
    assertThat(files).hasSize(9).allSatisfy(f -> assertThat(f.data()).hasSizeGreaterThan(5_000));
    var auvyx = Fonts.auvyx();
    assertThat(files)
        .extracting(AuvyxFonts.File::family)
        .containsOnly(auvyx.sans(), auvyx.mono(), auvyx.display());
  }

  @Example
  void platformFontsPerOperatingSystem() {
    assertThat(Fonts.platform("Mac OS X").sans()).startsWith(".AppleSystemUIFont");
    assertThat(Fonts.platform("Mac OS X").mono())
        .startsWith(".AppleSystemUIFontMonospaced, SF Mono, Menlo");
    assertThat(Fonts.platform("Windows 11").mono()).startsWith("Cascadia Mono, Consolas");
    assertThat(Fonts.platform("Linux").mono()).startsWith("monospace, DejaVu Sans Mono");
    for (var os :
        new String[] {
          "Mac OS X", "Windows 11", "Linux"
        }) { // code never falls back to a proportional font
      assertThat(Fonts.platform(os).mono())
          .doesNotContain("Inter")
          .doesNotContain("Helvetica")
          .doesNotContain("Segoe UI,");
    }
    assertThat(Theme.light().withFonts(Fonts.platform("Linux")).background())
        .isEqualTo(Theme.light().background());
    assertThat(Theme.light().fonts()).isEqualTo(Fonts.platform()); // native by default
    assertThat(Theme.dark().withFonts(Fonts.auvyx()).fonts().sans()).isEqualTo("Recursive");
  }

  /** WCAG 2 contrast ratio, the text composited over its opaque ground. */
  static double contrast(Color text, Color ground) {
    double a = text.alpha() / 255.0;
    double[] t = {
      text.red() * a + ground.red() * (1 - a),
      text.green() * a + ground.green() * (1 - a),
      text.blue() * a + ground.blue() * (1 - a)
    };
    double l1 = luminance(t[0], t[1], t[2]);
    double l2 = luminance(ground.red(), ground.green(), ground.blue());
    return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
  }

  private static double luminance(double r, double g, double b) {
    return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
  }

  private static double linear(double channel) {
    double c = channel / 255.0;
    return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  }
}
