package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Look;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Looks in Lotuspad: VS Code's Modern is the default, the choice is saved and applies at once to every part of the
 * window and to code, and a VS Code theme file can be imported.
 */
class ThemesTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("themes").toRealPath();
        Files.writeString(root.resolve("A.java"), "public class A {\n    int f() { return 1; }\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static String hex(lotus.api.Color c) {
        return String.format("#%08X", c.argb());
    }

    private final List<Prefs> saved = new ArrayList<>();
    private List<Path> chosen = List.of();

    private Headless<Pad.Model, Pad.Msg> start(Theme system, Prefs prefs) {
        return startWith(system, prefs, Optional.empty());
    }

    private Headless<Pad.Model, Pad.Msg> startWith(Theme system, Prefs prefs, Optional<lotus.kit.SyntaxTheme> syntax) {
        var shell = new Pad.Shell() {
            @Override
            public void reveal(Path file) {
            }

            @Override
            public void trash(Path file) {
            }

            @Override
            public void copy(String text) {
            }
        };
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new SettingsTest.Recording(), saved::add,
                Pad.Watcher.NONE, shell, () -> chosen);
        return Headless.start(Lotuspad.program(root, system, syntax, env, PadView.Chrome.PLAIN, prefs),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    // ---- the choice is saved ---------------------------------------------------------------------------

    @Provide
    Arbitrary<ThemeChoice> choices() {
        return Arbitraries.oneOf(Arbitraries.just((ThemeChoice) ThemeChoice.AUTO),
                Arbitraries.of(Look.bundled()).map(l -> (ThemeChoice) new ThemeChoice.Bundled(l.id())),
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8)
                        .map(n -> (ThemeChoice) new ThemeChoice.Imported(Path.of("/tmp/themes", n + ".json"))),
                net.jqwik.api.Combinators.combine(Arbitraries.of("sdras.night-owl", "acme.midnight", "a.b"),
                        Arbitraries.strings().withCharRange(' ', '~').withChars("é日").ofMinLength(1).ofMaxLength(12)
                                .map(String::strip).filter(l -> !l.isEmpty()))
                        .as((id, label) -> (ThemeChoice) new ThemeChoice.Installed(id, label)));
    }

    @Property
    void aChoiceReadsBackAsWritten(@ForAll("choices") ThemeChoice choice) {
        assertThat(ThemeChoice.parse(choice.print())).isEqualTo(choice);
        assertThat(Prefs.parse(Prefs.DEFAULT.theme(choice).print()).theme()).isEqualTo(choice);
    }

    @Example
    void anUnknownOrMissingChoiceIsTheDefault() {
        assertThat(ThemeChoice.parse(null)).isEqualTo(ThemeChoice.AUTO);
        assertThat(ThemeChoice.parse("solarized")).isEqualTo(ThemeChoice.AUTO);
        assertThat(ThemeChoice.parse("file:")).isEqualTo(ThemeChoice.AUTO);
        assertThat(Prefs.DEFAULT.theme()).isEqualTo(ThemeChoice.AUTO);
        assertThat(Prefs.parse("appearance=dark").theme()).isEqualTo(ThemeChoice.AUTO);
    }

    // ---- which look is drawn ---------------------------------------------------------------------------

    @Provide
    Arbitrary<Prefs.Appearance> appearances() {
        return Arbitraries.of(Prefs.Appearance.class);
    }

    @Property
    void automaticIsModernAsTheAppearanceSays(@ForAll("appearances") Prefs.Appearance a, @ForAll boolean systemDark) {
        var system = systemDark ? Theme.dark() : Theme.light();
        boolean dark = switch (a) {
            case SYSTEM -> systemDark;
            case LIGHT -> false;
            case DARK -> true;
        };
        var prefs = Prefs.DEFAULT.appearance(a);
        var look = prefs.look(system, Optional.empty());
        assertThat(look.id()).isEqualTo(dark ? "dark-modern" : "light-modern");
        assertThat(look.theme().darkMode()).isEqualTo(dark);
        assertThat(prefs.selectedTheme()).isEqualTo(a == Prefs.Appearance.SYSTEM ? ThemeChoice.AUTO
                : new ThemeChoice.Bundled(look.id()));
    }

    @Property
    void aBundledLookIsThatLookWhateverTheAppearance(@ForAll("appearances") Prefs.Appearance a, @ForAll boolean systemDark,
                                                     @ForAll("choices") ThemeChoice choice) {
        if (choice instanceof ThemeChoice.Bundled(var id)) {
            var look = Prefs.DEFAULT.appearance(a).theme(choice).look(systemDark ? Theme.dark() : Theme.light(),
                    Optional.empty());
            assertThat(look.id()).isEqualTo(id);
            assertThat(look.syntax()).isEqualTo(Look.bundled(id).orElseThrow().syntax());
        }
    }

    @Example
    void fontsAndTheTextScaleAreTheUsersWhateverTheLook() {
        var prefs = Prefs.DEFAULT.uiSize(16).uiFont(Prefs.UiFont.AUVYX);
        for (var look : Look.bundled()) {
            var drawn = prefs.theme(new ThemeChoice.Bundled(look.id())).look(Theme.light(), Optional.empty()).theme();
            assertThat(drawn.fonts()).isEqualTo(lotus.kit.Fonts.auvyx());
            assertThat(drawn.textScale()).isEqualTo(16 / 14f);
            assertThat(drawn.background()).isEqualTo(look.theme().background());
        }
        assertThat(Prefs.DEFAULT.look(Theme.light(), Optional.empty()).theme().fonts()).isEqualTo(Theme.light().fonts());
    }

    @Example
    void anImportedLookIsModernUntilItHasBeenRead() {
        var prefs = Prefs.DEFAULT.theme(new ThemeChoice.Imported(Path.of("/nowhere/x.json")));
        assertThat(prefs.look(Theme.dark(), Optional.empty()).id()).isEqualTo("dark-modern");
        var read = new Look("", "Mine", Theme.light(), lotus.kit.SyntaxTheme.of(Theme.light()));
        assertThat(prefs.look(Theme.dark(), Optional.of(read)).name()).isEqualTo("Mine");
    }

    // ---- the window ----------------------------------------------------------------------------------

    @Example
    void theDefaultWindowIsVsCodesModernAndFollowsTheSystem() {
        var light = start(Theme.light(), Prefs.DEFAULT);
        assertThat(light.dump()).contains("background=" + hex(Look.modern(false).theme().muted()))
                .contains("background=" + hex(Look.modern(false).theme().background()))
                .doesNotContain(hex(Theme.light().muted()));
        var dark = start(Theme.dark(), Prefs.DEFAULT);
        assertThat(dark.dump()).contains("background=" + hex(Look.modern(true).theme().muted()))
                .contains("background=" + hex(Look.modern(true).theme().background()));
    }

    @Example
    void codeIsColouredAsVsCodeColoursItByDefault() {
        var app = start(Theme.light(), Prefs.DEFAULT).send(new Harness.ShowView(Harness.View.EDITOR)).settle()
                .doubleClick("A.java").settle();
        var t = app.state().look(Theme.light()).theme();
        assertThat(app.state().colours(t)).isEqualTo(Look.modern(false).syntax());
        assertThat(app.state().colours(t).style("source.java", "keyword.control").color())
                .contains(lotus.api.Color.hex(0xAF00DB));
    }

    @Example
    void choosingALookChangesEveryPartAtOnceAndIsSaved() {
        var app = start(Theme.light(), Prefs.parse("appearance=dark")).send(new Harness.ShowView(Harness.View.EDITOR)).settle()
                .doubleClick("A.java").settle();
        assertThat(app.state().look(Theme.light()).id()).isEqualTo("dark-modern");
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
        assertThat(app.dump()).contains("text \"Theme\"").contains("text \"Follow system\"").contains("text \"Light Modern\"")
                .contains("text \"Dark Modern\"").contains("text \"Light+\"").contains("text \"Dark+\"")
                .contains("text \"Lotus Light\"").contains("text \"Lotus Dark\"").contains("text \"Import VS Code theme…\"")
                .doesNotContain("text \"Light\"", "text \"Dark\"", "text \"Automatic\"");

        app.press("Follow system").settle();
        var prefs = Prefs.parse(saved.getLast().print());
        assertThat(prefs.selectedTheme()).isEqualTo(ThemeChoice.AUTO);
        assertThat(prefs.look(Theme.light(), Optional.empty()).id()).isEqualTo("light-modern");
        assertThat(prefs.look(Theme.dark(), Optional.empty()).id()).isEqualTo("dark-modern");
        assertThat(app.state().look(Theme.light()).id()).isEqualTo("light-modern");

        app.press("Dark+").settle();
        var plus = Look.bundled("dark-plus").orElseThrow();
        assertThat(app.state().prefs().theme()).isEqualTo(new ThemeChoice.Bundled("dark-plus"));
        assertThat(saved.getLast().theme()).isEqualTo(new ThemeChoice.Bundled("dark-plus"));
        assertThat(app.dump()).contains("background=" + hex(plus.theme().background()))
                .contains("background=" + hex(plus.theme().muted()));
        assertThat(app.state().colours(app.state().look(Theme.light()).theme())).isEqualTo(plus.syntax());

        app.press("Lotus Light").settle();
        assertThat(app.dump()).contains("background=" + hex(Theme.light().muted()))
                .doesNotContain("background=" + hex(plus.theme().muted()));
        assertThat(app.state().colours(app.state().look(Theme.light()).theme()))
                .isEqualTo(Look.lotus(false).syntax());
    }

    @Example
    void choosingALookDropsTheSyntaxFileOpenedWithShiftCommandT() {
        var own = lotus.kit.SyntaxTheme.of(Theme.dark());
        var app = startWith(Theme.light(), Prefs.DEFAULT, Optional.of(own));
        assertThat(app.state().colours(Theme.light())).isEqualTo(own);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle().press("Light+").settle();
        assertThat(app.state().syntax()).isEmpty();
        assertThat(app.state().colours(Theme.light())).isEqualTo(Look.bundled("light-plus").orElseThrow().syntax());
    }

    // ---- importing ------------------------------------------------------------------------------------

    private Path write(String name, String text) throws IOException {
        var file = root.resolve(name);
        Files.writeString(file, text);
        return file;
    }

    private static final String BASE = """
            {
              // a VS Code theme, with comments and trailing commas
              "name": "Base",
              "type": "dark",
              "colors": { "editor.background": "#102030", "editor.foreground": "#E0E0E0", "sideBar.background": "#0A1018", },
              "tokenColors": [ { "scope": "keyword", "settings": { "foreground": "#FF8800" } }, ],
            }
            """;

    @Example
    void aThemeFileIsImportedWithItsIncludesAndAppliesToColoursAndCode() throws IOException {
        write("base.json", BASE);
        var child = write("mine.json", "{ \"name\": \"Mine\", \"include\": \"./base.json\","
                + " \"colors\": { \"focusBorder\": \"#00FF00\" } }");
        chosen = List.of(child);
        var app = start(Theme.light(), Prefs.DEFAULT);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle().press("Import VS Code theme…").settle();
        var expected = new ThemeChoice.Imported(child.toAbsolutePath().normalize());
        assertThat(app.state().prefs().theme()).isEqualTo(expected);
        assertThat(saved.getLast().theme()).isEqualTo(expected);
        var look = app.state().imported().orElseThrow();
        assertThat(look.name()).isEqualTo("Mine");
        assertThat(look.theme().darkMode()).isTrue();
        assertThat(look.theme().background()).isEqualTo(lotus.api.Color.hex(0x102030));
        assertThat(look.theme().ring()).isEqualTo(lotus.api.Color.hex(0x00FF00));
        assertThat(look.syntax().style("keyword").color()).contains(lotus.api.Color.hex(0xFF8800));
        assertThat(app.dump()).contains("background=" + hex(look.theme().background()))
                .contains("background=" + hex(look.theme().muted())).contains("text \"Mine\"");
        assertThat(app.state().colours(app.state().look(Theme.light()).theme())).isEqualTo(look.syntax());
    }

    @Example
    void aFileThatIsNotAThemeLeavesTheLookAloneAndSaysWhy() throws IOException {
        chosen = List.of(write("bad.json", "[1, 2"));
        var app = start(Theme.light(), Prefs.DEFAULT);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle().press("Import VS Code theme…").settle();
        assertThat(app.state().prefs().theme()).isEqualTo(ThemeChoice.AUTO);
        assertThat(app.state().imported()).isEmpty();
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Could not read the theme");
        assertThat(saved).isEmpty();
    }

    @Example
    void cancellingTheDialogChangesNothing() {
        chosen = List.of();
        var app = start(Theme.light(), Prefs.DEFAULT);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle().press("Import VS Code theme…").settle();
        assertThat(app.state().prefs()).isEqualTo(Prefs.DEFAULT);
        assertThat(saved).isEmpty();
    }

    @Example
    void anImportedThemeNamedInTheSettingsIsReadAtLaunch() throws IOException {
        write("base.json", BASE);
        var child = write("mine.json", "{ \"include\": \"./base.json\" }").toAbsolutePath().normalize();
        var app = start(Theme.light(), Prefs.DEFAULT.theme(new ThemeChoice.Imported(child)));
        assertThat(app.state().imported()).isPresent();
        assertThat(app.state().imported().orElseThrow().name()).isEqualTo("mine");
        assertThat(app.dump()).contains("background=" + hex(lotus.api.Color.hex(0x102030)));
    }

    @Example
    void anImportedThemeThatWentMissingFallsBackToModernWithANotice() {
        var gone = root.resolve("gone.json").toAbsolutePath().normalize();
        var app = start(Theme.light(), Prefs.DEFAULT.theme(new ThemeChoice.Imported(gone)));
        assertThat(app.state().imported()).isEmpty();
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Could not read the theme");
        assertThat(app.dump()).contains("background=" + hex(Look.modern(false).theme().background()));
    }

    @Example
    void anIncludeStaysInsideTheThemesFolder() throws IOException {
        var outer = Files.createTempFile("outer", ".json");
        Files.writeString(outer, BASE);
        var child = write("escape.json", "{ \"include\": \"../" + outer.getFileName() + "\" }");
        try {
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> Themes.read(child)))
                    .isInstanceOf(IOException.class).hasMessageContaining("could not be read");
        } finally {
            Files.deleteIfExists(outer);
        }
    }
}
