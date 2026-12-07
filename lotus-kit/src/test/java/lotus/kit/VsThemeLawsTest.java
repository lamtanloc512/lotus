package lotus.kit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import org.assertj.core.api.Assertions;

/**
 * Laws of the VS Code themes: the bundled six read, their includes merge, the mapping onto Lotus's
 * tokens is total (any set of keys gives every token) and keeps text readable.
 */
class VsThemeLawsTest {

  private static final List<String> VS =
      List.of("light-modern", "dark-modern", "light-plus", "dark-plus");

  private static VsTheme read(String file) {
    var text = Look.class.getResourceAsStream("themes/" + file);
    try (text) {
      return VsTheme.parse(
              new String(text.readAllBytes()),
              file,
              name ->
                  Optional.ofNullable(
                          Look.class.getResourceAsStream(
                              "themes/" + name.replaceFirst("^\\./", "")))
                      .map(in -> {
                        try (in) {
                          return new String(in.readAllBytes());
                        } catch (IOException e) {
                          throw new UncheckedIOException(e);
                        }
                      }))
          .fold(
              t -> t,
              err -> {
                throw new AssertionError(err);
              });
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  // ---- the bundled looks
  // -------------------------------------------------------------------------

  @Example
  void sixLooksShipInThePickersOrder() {
    assertThat(Look.bundled())
        .extracting(Look::id)
        .containsExactly(
            "light-modern", "dark-modern", "light-plus", "dark-plus", "lotus-light", "lotus-dark");
    assertThat(Look.bundled())
        .extracting(Look::name)
        .containsExactly(
            "Light Modern", "Dark Modern", "Light+", "Dark+", "Lotus Light", "Lotus Dark");
    assertThat(Look.bundled())
        .extracting(l -> l.theme().darkMode())
        .containsExactly(false, true, false, true, false, true);
    assertThat(Look.modern(false).id()).isEqualTo("light-modern");
    assertThat(Look.modern(true).id()).isEqualTo("dark-modern");
    assertThat(Look.lotus(true).id()).isEqualTo("lotus-dark");
  }

  @Example
  void includesMergeBaseFirstSoTheChildWins() {
    var modern = read("light_modern.json");
    var plus = read("light_plus.json");
    var base = read("light_vs.json");
    assertThat(modern.colors().get("editor.foreground"))
        .isEqualTo(Color.hex(0x3B3B3B)); // Modern's own
    assertThat(plus.colors().get("editor.foreground")).isEqualTo(Color.hex(0x000000)); // the base's
    assertThat(modern.colors())
        .containsKey("tab.selectedBackground"); // from Light (Visual Studio), two files up
    assertThat(modern.syntax().rules().size()).isEqualTo(plus.syntax().rules().size());
    assertThat(plus.syntax().rules().size()).isGreaterThan(base.syntax().rules().size());
    assertThat(modern.name()).isEqualTo("Light Modern");
  }

  @Example
  void codeIsColouredAsVsCodeColoursIt() {
    var dark = Look.modern(true).syntax();
    assertThat(dark.style("source.java", "keyword.control").color())
        .contains(Color.hex(0xC586C0)); // Dark+ rule
    assertThat(dark.style("source.java", "string.quoted.double").color())
        .contains(Color.hex(0xCE9178)); // Dark (VS) rule
    assertThat(dark.foreground()).contains(Color.hex(0xCCCCCC));
    assertThat(dark.background()).contains(Color.hex(0x1F1F1F));
    assertThat(dark.lineNumbers()).contains(Color.hex(0x6E7681));
    var light = Look.modern(false).syntax();
    assertThat(light.style("source.java", "keyword.control").color()).contains(Color.hex(0xAF00DB));
    assertThat(light.background()).contains(Color.WHITE);
  }

  @Example
  void everyBundledLookSetsEveryTokenAndFollowsItsKind() {
    for (var look : Look.bundled()) {
      var t = look.theme(); // the Theme constructor rejects an unset colour
      assertThat(t.radius()).isEqualTo(10f);
      assertThat(t.spacing()).isEqualTo(Theme.DEFAULT_SPACING);
      assertThat(t.fonts()).isEqualTo(Fonts.platform());
      assertThat(Colors.luminance(t.background()) < 0.4).as(look.name()).isEqualTo(t.darkMode());
      assertThat(look.syntax().rules()).isNotEmpty();
    }
  }

  @Example
  void theWindowsGreyAndPageComeFromTheirWorkbenchKeys() {
    var light = Look.modern(false).theme();
    assertThat(light.background()).isEqualTo(Color.WHITE);
    assertThat(light.muted()).isEqualTo(Color.hex(0xF8F8F8));
    assertThat(light.primary()).isEqualTo(Color.hex(0x005FB8));
    assertThat(light.ring()).isEqualTo(Color.hex(0x005FB8));
    assertThat(light.selected()).isEqualTo(Color.hex(0xE4E6F1));
    assertThat(light.fieldBorder()).isEqualTo(Color.hex(0xCECECE));
    var dark = Look.modern(true).theme();
    assertThat(dark.background()).isEqualTo(Color.hex(0x1F1F1F));
    assertThat(dark.muted()).isEqualTo(Color.hex(0x181818));
    assertThat(dark.card()).isEqualTo(Color.hex(0x202020));
    assertThat(dark.border()).isEqualTo(Color.hex(0x2B2B2B));
    assertThat(dark.primary()).isEqualTo(Color.hex(0x0078D4));
    assertThat(dark.statusBar()).isEqualTo(Color.hex(0x181818));
    assertThat(dark.secondary())
        .as("button.secondaryBackground is see-through: the badge colour stands in")
        .isEqualTo(Color.hex(0x616161));
  }

  @Example
  void aColouredStatusBarIsNotUsedUnderTextItCannotCarry() {
    var plus = Look.bundled("dark-plus").orElseThrow().theme();
    assertThat(plus.statusBar()).isEqualTo(plus.muted()); // Dark+'s own status bar is blue
  }

  /**
   * The pairs a bundled VS look must keep at 4.5:1; Dark+ and Light+ share Modern's, with the
   * base's defaults.
   */
  private static List<ThemeTest.Pair> pairs(Theme t) {
    return new ArrayList<>(ThemeTest.textPairs(t));
  }

  @Example
  void textKeepsFourAndAHalfToOneOnItsGroundInEveryBundledLook() {
    for (var look : Look.bundled()) {
      for (var pair : pairs(look.theme())) {
        assertThat(
                Colors.contrast(pair.text(), Colors.over(pair.ground(), look.theme().background())))
            .as("%s: %s", look.name(), pair.name())
            .isGreaterThanOrEqualTo(4.5);
      }
    }
  }

  // ---- the mapping is total, readable and bounded
  // ----------------------------------------------------

  private static final List<String> KEYS =
      List.of(
          "editor.background",
          "editor.foreground",
          "foreground",
          "sideBar.background",
          "titleBar.activeBackground",
          "activityBar.background",
          "editorWidget.background",
          "menu.background",
          "dropdown.background",
          "descriptionForeground",
          "tab.inactiveForeground",
          "list.hoverBackground",
          "button.background",
          "button.foreground",
          "button.secondaryBackground",
          "button.secondaryForeground",
          "badge.background",
          "badge.foreground",
          "panel.border",
          "editorGroup.border",
          "input.border",
          "input.background",
          "focusBorder",
          "tab.selectedBackground",
          "tab.selectedForeground",
          "statusBar.background",
          "editorError.foreground",
          "editorWarning.foreground",
          "editorInfo.foreground",
          "gitDecoration.addedResourceForeground",
          "editorGutter.addedBackground",
          "errorForeground",
          "textLink.foreground",
          "editorLineNumber.foreground",
          "editorIndentGuide.background1",
          "editor.selectionBackground");

  @Provide
  Arbitrary<Color> colours() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 255),
            Arbitraries.integers().between(0, 255),
            Arbitraries.integers().between(0, 255),
            Arbitraries.integers().between(0, 255))
        .as(Color::rgba);
  }

  @Provide
  Arbitrary<VsTheme> themes() {
    return Combinators.combine(
            Arbitraries.of(true, false),
            Arbitraries.of(KEYS)
                .flatMap(key -> colours().map(c -> Map.entry(key, c)))
                .list()
                .ofMaxSize(40))
        .as((dark, entries) -> {
          var colors = new LinkedHashMap<String, Color>();
          entries.forEach(e -> colors.put(e.getKey(), e.getValue()));
          return new VsTheme("generated", dark, colors, SyntaxTheme.of(Theme.light()));
        });
  }

  @Property
  void anySetOfKeysGivesEveryTokenAndTheKind(@ForAll("themes") VsTheme theme) {
    var t = theme.theme();
    assertThat(t.darkMode()).isEqualTo(theme.dark());
    assertThat(t.background().alpha()).as("the page is opaque").isEqualTo(255);
    assertThat(t.muted().alpha()).as("the window's grey is opaque").isEqualTo(255);
    assertThat(t.card().alpha()).isEqualTo(255);
    assertThat(theme.look().syntax().background()).isPresent();
  }

  @Property
  void meaningColoursAndMutedTextReadWheneverTheTextDoes(@ForAll("themes") VsTheme theme) {
    var t = theme.theme();
    for (var ground : List.of(t.background(), t.card())) {
      double ceiling = Math.min(Colors.AA, Colors.contrast(t.foreground(), ground));
      for (var tone :
          List.of(t.success(), t.warning(), t.destructive(), t.info(), t.mutedForeground())) {
        assertThat(Colors.contrast(tone, ground)).isGreaterThanOrEqualTo(ceiling - 0.05);
      }
    }
  }

  @Property
  void readableNeverMovesAnInkThatAlreadyReads(
      @ForAll("colours") Color ink,
      @ForAll("colours") Color toward,
      @ForAll("colours") Color ground) {
    var g = Colors.over(ground, Color.WHITE);
    var i = Colors.over(ink, g);
    if (Colors.contrast(i, g) >= Colors.AA) {
      assertThat(Colors.readable(i, toward, g)).isEqualTo(i);
    }
  }

  @Property
  void readableReadsAsWellAsItsTargetUpToAA(
      @ForAll("colours") Color ink,
      @ForAll("colours") Color toward,
      @ForAll("colours") Color ground) {
    var g = Colors.over(ground, Color.WHITE);
    var i = Colors.over(ink, g);
    var to = Colors.over(toward, g);
    var out = Colors.readable(i, to, g);
    assertThat(Colors.contrast(out, g))
        .isGreaterThanOrEqualTo(Math.min(Colors.AA, Colors.contrast(to, g)) - 0.05);
  }

  @Property
  void overAnOpaqueGroundIsOpaqueAndMixKeepsItsEnds(
      @ForAll("colours") Color a, @ForAll("colours") Color b) {
    assertThat(Colors.over(a, Color.WHITE).alpha()).isEqualTo(255);
    assertThat(Colors.mix(a, b, 0)).isEqualTo(a);
    assertThat(Colors.mix(a, b, 1)).isEqualTo(b);
  }

  @Property
  void contrastIsSymmetricBetweenOpaqueColoursAndAtLeastOne(
      @ForAll("colours") Color a, @ForAll("colours") Color b) {
    var x = Colors.over(a, Color.WHITE);
    var y = Colors.over(b, Color.WHITE);
    assertThat(Colors.contrast(x, y)).isCloseTo(Colors.contrast(y, x), Assertions.within(1e-9));
    assertThat(Colors.contrast(x, y)).isGreaterThanOrEqualTo(1.0);
  }

  // ---- reading files
  // -------------------------------------------------------------------------------

  private static Optional<String> none(String name) {
    return Optional.empty();
  }

  @Example
  void aThemeThatIncludesAFileWeCannotReadSaysSo() {
    var r =
        VsTheme.parse("{\"include\": \"./base.json\", \"colors\": {}}", "x", VsThemeLawsTest::none);
    assertThat(r).isInstanceOf(Result.Err.class);
    assertThat(((Result.Err<VsTheme>) r).message()).contains("./base.json");
  }

  @Example
  void includesThatLoopStopAtTheDepthLimit() {
    var r =
        VsTheme.parse(
            "{\"include\": \"a.json\"}", "x", name -> Optional.of("{\"include\": \"a.json\"}"));
    assertThat(((Result.Err<VsTheme>) r).message()).contains("deep");
  }

  @Example
  void tokenColorsInAnotherFileAreRead() {
    var files =
        Map.of(
            "rules.json",
            "[{\"scope\": \"keyword\", \"settings\": {\"foreground\": \"#112233\"}}]");
    var r =
        VsTheme.parse(
            "{\"type\": \"dark\", \"colors\": {}, \"tokenColors\": \"./rules.json\"}",
            "x",
            name -> Optional.ofNullable(files.get(name.replaceFirst("^\\./", ""))));
    var theme = ((Result.Ok<VsTheme>) r).value();
    assertThat(theme.dark()).isTrue();
    assertThat(theme.syntax().style("keyword").color()).contains(Color.hex(0x112233));
  }

  @Example
  void theKindIsReadFromTheBackgroundWhenTheFileSaysNone() {
    var dark =
        VsTheme.parse(
            "{\"colors\": {\"editor.background\": \"#101010\"}, \"tokenColors\": []}",
            "d",
            VsThemeLawsTest::none);
    var light =
        VsTheme.parse(
            "{\"colors\": {\"editor.background\": \"#fafafa\"}, \"tokenColors\": []}",
            "l",
            VsThemeLawsTest::none);
    assertThat(((Result.Ok<VsTheme>) dark).value().dark()).isTrue();
    assertThat(((Result.Ok<VsTheme>) light).value().dark()).isFalse();
  }

  @Example
  void whatIsNotAThemeIsAnError() {
    assertThat(VsTheme.parse("[1, 2]", "x", VsThemeLawsTest::none)).isInstanceOf(Result.Err.class);
    assertThat(VsTheme.parse("{", "x", VsThemeLawsTest::none)).isInstanceOf(Result.Err.class);
  }

  @Property
  void aFileWithNoIncludeIsReadWhateverTheNameOfItsFiles(
      @ForAll @IntRange(min = 0, max = 5) int n) {
    var colors = new StringBuilder();
    for (int i = 0; i < n; i++) {
      colors
          .append(i > 0 ? "," : "")
          .append("\"k")
          .append(i)
          .append("\": \"#0000")
          .append(10 + i)
          .append("\"");
    }
    var r =
        VsTheme.parse(
            "{\"colors\": {" + colors + "}, \"tokenColors\": []}", "n", VsThemeLawsTest::none);
    assertThat(((Result.Ok<VsTheme>) r).value().colors()).hasSize(n);
  }
}
