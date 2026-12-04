package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.core.FocusTree;
import lotus.core.Headless;
import lotus.core.LayoutBox;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Fonts;
import lotus.kit.Theme;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The UI and code fonts are any font on the machine, picked from a list in Settings. */
class FontSettingTest {

    private static final Fonts SYSTEM = new Fonts("System Sans", "System Mono", "System Sans");
    private static final List<String> INSTALLED = List.of("Arial", "Georgia", "Helvetica Neue", "Menlo", "New York");

    @Example
    void theUiFontIsTheSystemsAuvyxOrTheOneNamed() {
        assertThat(Prefs.DEFAULT.uiFonts(SYSTEM)).isEqualTo(SYSTEM);
        assertThat(Prefs.DEFAULT.option("ui_font_family", "auvyx").uiFonts(SYSTEM)).isEqualTo(Fonts.auvyx());
        assertThat(Prefs.DEFAULT.option("ui_font_family", "system").uiFonts(SYSTEM)).isEqualTo(SYSTEM);
        assertThat(Prefs.DEFAULT.option("ui_font_family", "Georgia").uiFonts(SYSTEM))
                .isEqualTo(new Fonts("Georgia", "System Mono", "Georgia"));
        assertThat(Prefs.DEFAULT.uiFont(Prefs.UiFont.AUVYX).uiFonts(SYSTEM)).as("an older settings file")
                .isEqualTo(Fonts.auvyx());
    }

    @Provide
    Arbitrary<String> typed() {
        return Arbitraries.of("", "e", "NEW", "ar", "x", " men ", "a");
    }

    @Property
    void theListHoldsWhatIsTypedEachFontOnceThoseStartingWithItFirst(@ForAll("typed") String typed) {
        var shown = SettingsView.matching(INSTALLED, typed);
        var q = typed.strip().toLowerCase(Locale.ROOT);
        assertThat(INSTALLED).containsAll(shown);
        assertThat(shown).doesNotHaveDuplicates();
        assertThat(shown).allSatisfy(f -> assertThat(f.toLowerCase(Locale.ROOT)).contains(q));
        assertThat(shown).hasSize((int) INSTALLED.stream().filter(f -> f.toLowerCase(Locale.ROOT).contains(q)).count());
        int firstHolding = (int) shown.stream().takeWhile(f -> f.toLowerCase(Locale.ROOT).startsWith(q)).count();
        assertThat(shown.subList(firstHolding, shown.size()))
                .noneSatisfy(f -> assertThat(f.toLowerCase(Locale.ROOT)).startsWith(q));
    }

    @Example
    void typingInTheFieldListsTheInstalledFontsAndAPressSetsOne() throws IOException {
        var root = Files.createTempDirectory("font-setting").toRealPath();
        var app = Headless.start(Lotuspad.program(root, Theme.light()), Size.of(1200, 800), TextMeasurer.monospace(),
                Platform.MAC).settle();
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle()
                .send(new Settings.Search("UI font"))
                .send(new Settings.FontsListed(INSTALLED)).settle();
        assertThat(app.dump()).doesNotContain("\"Georgia\"");
        var field = FocusTree.focusables(app.measured()).stream()
                .filter(target -> target.input().map(Node.Input::placeholder).filter("System"::equals).isPresent())
                .findFirst().orElseThrow();
        var at = field.box().bounds().center();
        app.click(at.x(), at.y()).key("mod-a").settle();
        assertThat(app.focused()).contains(field.id());
        app.type("g").settle();
        assertThat(app.focused()).contains(field.id());
        app.send(new Settings.FontsListed(List.of())).settle().type("e").settle();
        app.send(new Settings.FontsListed(INSTALLED)).settle().type("o").settle();
        assertThat(app.focused()).contains(field.id());
        assertThat(app.editing().orElseThrow().text().toString()).isEqualTo("geo");
        assertThat(app.dump()).contains("\"Georgia\"", "1 font on this machine.").doesNotContain("\"Menlo\"");
        app.press("Georgia").settle();
        assertThat(app.state().prefs().options().text("ui_font_family")).isEqualTo("Georgia");
        assertThat(families(app.laidOut().root())).contains("Georgia");
    }

    private static java.util.Set<String> families(LayoutBox<?> box) {
        var out = new java.util.HashSet<String>();
        if (box.content() instanceof Node.Text<?> t) {
            t.style().fontFamily().ifPresent(out::add);
        }
        for (var c : box.children()) {
            out.addAll(families(c));
        }
        return out;
    }
}
