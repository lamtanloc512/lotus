package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Look;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.pad.agent.SessionStore;
import lotus.pad.look.ExtensionIndex;
import lotus.pad.look.ThemeChoice;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Select Color Theme, headless: ⌘K ⌘T opens it on the theme worn, ↑ ↓ and typing wear the chosen
 * row without saving, Enter keeps and saves it, Escape puts back what was worn; an installed
 * extension's themes are listed once read.
 */
class ThemePickerTest {

  private Path dir;
  private final List<Prefs> saved = new ArrayList<>();

  @BeforeTry
  void folder() throws IOException {
    dir = Files.createTempDirectory("lotuspad-themes");
    saved.clear();
  }

  @AfterTry
  void clean() throws IOException {
    try (var walk = Files.walk(dir)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Pad.Model, Pad.Msg> start(Extensions store, Prefs prefs) throws IOException {
    var root = Files.createDirectories(dir.resolve("project"));
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new SettingsTest.Recording(),
            saved::add,
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            List::of,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            ProcessPort.NONE,
            HotExit.Backups.NONE,
            Consoles.immediate(ProcessPort.NONE),
            HotExit.Backups.NONE,
            store,
            Gallery.NONE);
    return Headless.start(
            Lotuspad.program(
                root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private Headless<Pad.Model, Pad.Msg> start() throws IOException {
    return start(Extensions.NONE, Prefs.DEFAULT);
  }

  private static Optional<ThemePicker.Open> open(Headless<Pad.Model, Pad.Msg> app) {
    return app.state().code().palette().themes();
  }

  private static ThemeChoice chosen(Headless<Pad.Model, Pad.Msg> app) {
    var o = open(app).orElseThrow();
    return ThemePicker.rows(o).get(o.selected()).choice();
  }

  private static final ThemeChoice.Bundled DARK = new ThemeChoice.Bundled(Look.modern(true).id());

  @Example
  void theKeysOpenItOnTheThemeWornWithEveryThemeListed() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle();
    assertThat(open(app)).isPresent();
    assertThat(chosen(app)).isEqualTo(ThemeChoice.AUTO);
    var dump = app.dump();
    assertThat(dump).contains("theme-picker-text").contains("text \"Follow system\"");
    for (var look : Look.bundled()) {
      assertThat(dump).contains("text \"" + look.name() + "\"");
    }
  }

  @Example
  void itIsACommandInTheViewCategory() {
    var command = PadCommands.REGISTRY.find(ThemePicker.ID).orElseThrow();
    assertThat(command.title()).isEqualTo("Select Color Theme…");
    assertThat(command.category()).isEqualTo("View");
    assertThat(PadCommands.keyLabel(ThemePicker.ID.value(), Platform.MAC)).contains("⌘K ⌘T");
  }

  @Example
  void movingWearsTheRowWithoutSavingAndEscapePutsBackWhatWasWorn() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle();
    var before = app.state().prefs();
    app.key("down").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(chosen(app)).isNotEqualTo(ThemeChoice.AUTO);
    app.key("down").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(chosen(app));
    assertThat(saved).isEmpty();
    app.key("escape").settle();
    assertThat(open(app)).isEmpty();
    assertThat(app.state().prefs()).isEqualTo(before);
    assertThat(saved).isEmpty();
  }

  @Example
  void typingWearsTheFirstMatchAndEnterKeepsAndSavesIt() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle().type("dark modern").settle();
    assertThat(ThemePicker.rows(open(app).orElseThrow()))
        .extracting(ThemePicker.Item::choice)
        .containsExactly(DARK, ThemeChoice.AUTO);
    assertThat(app.state().prefs().theme()).isEqualTo(DARK);
    assertThat(app.state().look(Theme.light()).theme().darkMode()).isTrue();
    app.key("enter").settle();
    assertThat(open(app)).isEmpty();
    assertThat(app.state().prefs().theme()).isEqualTo(DARK);
    assertThat(saved.getLast().theme()).isEqualTo(DARK);
  }

  @Example
  void textThatMatchesNothingSaysSoWearsWhatWasWornAndEnterOnlyCloses() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle().key("down").settle().type("zzzq").settle();
    assertThat(app.dump()).contains("No theme matches");
    assertThat(app.state().prefs().theme()).isEqualTo(ThemeChoice.AUTO);
    app.key("enter").settle();
    assertThat(open(app)).isEmpty();
    assertThat(saved).isEmpty();
  }

  @Example
  void aClickOnARowKeepsIt() throws IOException {
    var app = start().key("mod-k").key("mod-t").settle();
    app.press(Look.bundled().get(2).name()).settle();
    assertThat(open(app)).isEmpty();
    assertThat(saved.getLast().theme())
        .isEqualTo(new ThemeChoice.Bundled(Look.bundled().get(2).id()));
  }

  @Example
  void aTabsSyntaxColoursGiveWayWhilePreviewingAndComeBackOnEscape() throws IOException {
    var app = start();
    var colours = SyntaxTheme.parse(ExtensionsTest.THEME, "owl").fold(s -> s, e -> null);
    var shown = app.state().syntax(Optional.ofNullable(colours));
    var o =
        new ThemePicker.Open(
            "",
            0,
            ThemeChoice.AUTO,
            Prefs.Appearance.SYSTEM,
            Optional.empty(),
            shown.syntax(),
            Settings.Shelf.EMPTY);
    var item = ThemePicker.items(o).get(1);
    assertThat(ThemePicker.worn(shown, o, item).syntax()).isEmpty();
    assertThat(ThemePicker.restored(ThemePicker.worn(shown, o, item), o).syntax())
        .isEqualTo(shown.syntax());
  }

  @Example
  void anInstalledExtensionsThemesAreListedOnceReadAndPreviewWithTheirLook() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    store.install(
        ExtensionsTest.zip(
            dir.resolve("owl.vsix"),
            Map.of(
                "extension/package.json",
                ExtensionsTest.packageJson("1.0.0"),
                "extension/themes/owl.json",
                ExtensionsTest.THEME)),
        ExtensionIndex.Source.FILE);
    var app = start(store, Prefs.DEFAULT).key("mod-k").key("mod-t").settle();
    assertThat(app.dump()).contains("text \"Night Owl\"");
    app.type("night owl").settle();
    var owl = new ThemeChoice.Installed("sdras.night-owl", "Night Owl");
    assertThat(app.state().prefs().theme()).isEqualTo(owl);
    assertThat(app.state().imported().orElseThrow().theme().background())
        .isEqualTo(Color.hex(0x011627));
    app.key("enter").settle();
    assertThat(saved.getLast().theme()).isEqualTo(owl);
  }

  @Example
  void anOldAppearanceOverrideOpensOnItsModernLookAndEscapeKeepsIt() throws IOException {
    var prefs = Prefs.DEFAULT.appearance(Prefs.Appearance.DARK);
    var app = start(Extensions.NONE, prefs).key("mod-k").key("mod-t").settle();
    assertThat(chosen(app)).isEqualTo(DARK);
    app.key("up").settle().key("escape").settle();
    assertThat(app.state().prefs()).isEqualTo(prefs);
  }

  // ---- law
  // ----------------------------------------------------------------------------------------

  @Provide
  Arbitrary<List<Pad.Msg>> steps() {
    Arbitrary<Pad.Msg> move = Arbitraries.integers().between(-3, 3).map(ThemePicker.Move::new);
    Arbitrary<Pad.Msg> typed =
        Arbitraries.of("", "dark", "light", "lotus", "modern", "zz", "o")
            .map(ThemePicker.Typed::new);
    return Arbitraries.oneOf(move, typed).list().ofMaxSize(8);
  }

  @Provide
  Arbitrary<Prefs> prefs() {
    var themes = new ArrayList<ThemeChoice>();
    themes.add(ThemeChoice.AUTO);
    Look.bundled().forEach(l -> themes.add(new ThemeChoice.Bundled(l.id())));
    return Arbitraries.of(themes)
        .flatMap(t ->
            Arbitraries.of(Prefs.Appearance.values())
                .map(a -> Prefs.DEFAULT.appearance(a).theme(t)));
  }

  @Property(tries = 40)
  void openingThenEscapeLeavesWhatIsWornAsItWasAndSavesNothing(
      @ForAll("prefs") Prefs prefs, @ForAll("steps") List<Pad.Msg> steps) throws IOException {
    var app = start(Extensions.NONE, prefs);
    var before = app.state();
    app.send(new ThemePicker.Show()).settle();
    for (var step : steps) {
      app.send(step).settle();
    }
    app.send(new ThemePicker.Close()).settle();
    assertThat(app.state().prefs()).isEqualTo(before.prefs());
    assertThat(app.state().imported()).isEqualTo(before.imported());
    assertThat(app.state().syntax()).isEqualTo(before.syntax());
    assertThat(saved).isEmpty();
  }

  @Property(tries = 40)
  void enterKeepsTheChosenRow(@ForAll("prefs") Prefs prefs, @ForAll("steps") List<Pad.Msg> steps)
      throws IOException {
    var app = start(Extensions.NONE, prefs).send(new ThemePicker.Show()).settle();
    for (var step : steps) {
      app.send(step).settle();
    }
    var o = open(app).orElseThrow();
    var rows = ThemePicker.rows(o);
    app.send(new ThemePicker.Confirm()).settle();
    if (rows.isEmpty()) {
      assertThat(saved).isEmpty();
    } else {
      assertThat(saved.getLast().theme()).isEqualTo(rows.get(o.selected()).choice());
    }
  }
}
