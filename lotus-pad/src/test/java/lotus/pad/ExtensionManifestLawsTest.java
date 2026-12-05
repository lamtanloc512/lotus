package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Manifests: Lotuspad's reads back what it renders, every path stays inside the extension, reading never throws,
 * and a VS Code package.json gives its themes.
 */
class ExtensionManifestLawsTest {

    @Provide
    Arbitrary<ExtensionManifest> manifests() {
        var part = Arbitraries.strings().withCharRange('a', 'z').withChars("09-").ofMinLength(1).ofMaxLength(6)
                .filter(s -> s.charAt(0) != '-');
        var id = Combinators.combine(part, part).as((a, b) -> a + "." + b);
        var words = Arbitraries.strings().withCharRange('!', '~').withChars("é 日\"\\\t").ofMinLength(1).ofMaxLength(10)
                .map(String::strip).filter(s -> !s.isEmpty());
        var n = Arbitraries.integers().between(0, 9);
        var version = Combinators.combine(n, n, n).as((a, b, c) -> new Semver(a, b, c, ""));
        var api = Arbitraries.of(Semver.Range.ANY, Semver.Range.parse("^1.0.0").orElseThrow(),
                Semver.Range.parse(">=0.5.0").orElseThrow(), Semver.Range.parse("1.0.0").orElseThrow());
        var path = part.list().ofMinSize(1).ofMaxSize(3).map(l -> String.join("/", l) + ".json");
        var theme = Combinators.combine(words, Arbitraries.of(ExtensionManifest.Ui.values()), path)
                .as(ExtensionManifest.Theme::new);
        var themes = theme.list().ofMaxSize(3).uniqueElements(ExtensionManifest.Theme::label);
        var description = Arbitraries.oneOf(Arbitraries.just(""), words);
        return Combinators.combine(id, version, words, description, api, themes)
                .as((i, v, name, d, a, t) -> new ExtensionManifest(i, v, name, d, ExtensionManifest.Format.LOTUS, a, t));
    }

    @Property
    void whatIsRenderedReadsBack(@ForAll("manifests") ExtensionManifest m) {
        assertThat(ExtensionManifest.lotus(m.render())).isEqualTo(Result.ok(m));
    }

    @Property
    void aPathKeptIsInsideTheFolder(@ForAll String path) {
        ExtensionManifest.inside(path).ifPresent(p -> {
            assertThat(p).doesNotStartWith("/");
            assertThat(p.split("/")).doesNotContain("..", ".", "");
            assertThat(p).doesNotContain("\\");
            assertThat(ExtensionManifest.inside(p)).contains(p);
        });
    }

    @Property
    void readingNeverThrows(@ForAll String text) {
        assertThat(ExtensionManifest.vscode(text)).isNotNull();
        assertThat(ExtensionManifest.lotus(text)).isNotNull();
    }

    @Example
    void aVsCodePackageGivesItsThemes() {
        var text = """
                {
                  "name": "theme-dracula",
                  "displayName": "Dracula Official",
                  "description": "Official Dracula Theme.",
                  "version": "2.25.1",
                  "publisher": "dracula-theme",
                  "engines": { "vscode": "^1.13.0" },
                  "contributes": {
                    "themes": [
                      { "label": "Dracula", "uiTheme": "vs-dark", "path": "./theme/dracula.json" },
                      { "label": "Dracula Soft", "uiTheme": "vs-dark", "path": "./theme/dracula-soft.json" }
                    ]
                  }
                }
                """;
        var m = ExtensionManifest.vscode(text);
        assertThat(m.isOk()).isTrue();
        var got = ((Result.Ok<ExtensionManifest>) m).value();
        assertThat(got.id()).isEqualTo("dracula-theme.theme-dracula");
        assertThat(got.name()).isEqualTo("Dracula Official");
        assertThat(got.themes()).extracting(ExtensionManifest.Theme::path)
                .containsExactly("theme/dracula.json", "theme/dracula-soft.json");
    }

    @Example
    void everyMistakeIsNamedAtOnce() {
        var text = """
                {"id": "Bad Id", "version": "one", "lotus": "^2.0.0",
                 "contributes": {"themes": [{"label": "x", "uiTheme": "vs", "path": "../escape.json"}]}}
                """;
        var m = ExtensionManifest.lotus(text);
        assertThat(m).isInstanceOf(Result.Err.class);
        var message = ((Result.Err<ExtensionManifest>) m).message();
        assertThat(message).contains("id must be", "version must be", "extension API ^2.0.0", "stay inside");
        assertThat(List.of(message.split("; "))).hasSize(4);
    }
}
