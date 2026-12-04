package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A settings.json reads back as written, takes Zed's comments and nesting, and names what it cannot use. */
class SettingsFileLawsTest {

    @Provide
    Arbitrary<List<Setting>> some() {
        return Arbitraries.of(SettingsCatalog.ALL).list().ofMaxSize(10).uniqueElements();
    }

    @Provide
    Arbitrary<String> values() {
        return Arbitraries.oneOf(Arbitraries.of("true", "false", "3", "12", "always", "none", "bar", "a, b"),
                Arbitraries.strings().ofMaxLength(10));
    }

    @Property(tries = 500)
    void readingWhatWasPrintedGivesBackEverySetting(@ForAll("some") List<Setting> settings, @ForAll("values") String value) {
        var p = Prefs.DEFAULT;
        for (var s : settings) {
            p = s.set(p, value);
        }
        var back = SettingsFile.apply(Prefs.DEFAULT, SettingsFile.read(SettingsFile.print(p)));
        for (var s : SettingsCatalog.ALL) {
            assertThat(s.value(back)).as(s.key()).isEqualTo(s.value(p));
        }
        assertThat(SettingsFile.read(SettingsFile.print(p)).problems()).isEmpty();
    }

    @Property(tries = 500)
    void readingNeverThrows(@ForAll String text) {
        assertThat(SettingsFile.read(text)).isNotNull();
    }

    @Example
    void theDefaultsReadBackAsTheDefaults() {
        var r = SettingsFile.read(SettingsFile.defaults());
        assertThat(r.problems()).isEmpty();
        assertThat(r.values()).hasSize(SettingsCatalog.ALL.size());
    }

    @Example
    void zedsShapeIsRead() {
        var r = SettingsFile.read("""
                // my settings
                {
                  "buffer_font_size": 16, /* bigger */
                  "gutter": { "line_numbers": false },
                  "git.inline_blame.enabled": false,
                  "theme": { "mode": "dark" },
                  "tab_size": "wide",
                }
                """);
        assertThat(r.values()).containsEntry("buffer_font_size", "16").containsEntry("gutter.line_numbers", "false")
                .containsEntry("git.inline_blame.enabled", "false").doesNotContainKey("tab_size");
        assertThat(r.problems()).containsExactly("Unknown setting theme.mode.", "tab_size cannot be wide.");
    }

    @Example
    void aSettingLeftOutGoesBackToItsDefault() {
        var p = SettingsCatalog.find("buffer_font_size").orElseThrow().set(Prefs.DEFAULT, "20");
        assertThat(SettingsFile.apply(p, SettingsFile.read("{}")).codeSize()).isEqualTo(Prefs.DEFAULT.codeSize());
    }

    @Example
    void stringsKeepWhatLooksLikeComments() {
        assertThat(SettingsFile.plain("{\"a\": \"// not a comment, /* nor this */\",}"))
                .isEqualTo("{\"a\": \"// not a comment, /* nor this */\"}");
    }
}
