package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The servers' configuration: it reads back, merges like a monoid, and the later file wins field by field. */
class ServerConfigLawsTest {

    @Provide
    Arbitrary<ServerConfig> configs() {
        var words = Arbitraries.strings().withCharRange('!', '~').withChars("é 日\"\\").ofMinLength(1).ofMaxLength(8);
        var command = words.list().ofMinSize(1).ofMaxSize(3).optional();
        var disabled = Arbitraries.of(true, false).optional();
        var json = Arbitraries.maps(Arbitraries.of("a", "b", "c"),
                        Arbitraries.oneOf(words, Arbitraries.integers().between(-5, 5).map(String::valueOf)))
                .ofMaxSize(3).map(m -> new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(m)).optional();
        var entry = net.jqwik.api.Combinators.combine(command, disabled, json, json)
                .as(ServerConfig.Entry::new);
        return Arbitraries.maps(Arbitraries.of("python", "java", "go", "rust"), entry).ofMaxSize(4)
                .map(ServerConfig::new);
    }

    @Property
    void whatIsRenderedReadsBack(@ForAll("configs") ServerConfig c) {
        var read = ServerConfig.parse(c.render());
        assertThat(read.problems()).isEmpty();
        assertThat(read.config()).isEqualTo(c);
    }

    @Property
    void thenIsAssociative(@ForAll("configs") ServerConfig a, @ForAll("configs") ServerConfig b,
                           @ForAll("configs") ServerConfig c) {
        assertThat(a.then(b).then(c)).isEqualTo(a.then(b.then(c)));
    }

    @Property
    void emptyIsTheUnit(@ForAll("configs") ServerConfig a) {
        assertThat(ServerConfig.EMPTY.then(a)).isEqualTo(a);
        assertThat(a.then(ServerConfig.EMPTY)).isEqualTo(a);
    }

    @Property
    void aFieldTheLaterFileSetsWinsAndTheRestStay(@ForAll("configs") ServerConfig a, @ForAll("configs") ServerConfig b) {
        var both = a.then(b);
        for (var language : List.of("python", "java", "go", "rust")) {
            var x = a.of(language);
            var y = b.of(language);
            var z = both.of(language);
            assertThat(z.command()).isEqualTo(y.command().or(x::command));
            assertThat(z.disabled()).isEqualTo(y.disabled().or(x::disabled));
            assertThat(z.settings()).isEqualTo(y.settings().or(x::settings));
            assertThat(z.init()).isEqualTo(y.init().or(x::init));
        }
    }

    @Example
    void aFileReadsWithItsSettingsAndProblems() {
        var read = ServerConfig.parse("""
                {"languageServers": {
                  "python": {"command": "basedpyright-langserver --stdio",
                             "settings": {"python": {"analysis": {"typeCheckingMode": "strict"}}},
                             "initializationOptions": {"x": 1}},
                  "java": {"disabled": true},
                  "go": {"command": 3},
                  "rust": 4}}
                """);
        var c = read.config();
        assertThat(c.of("python").command()).contains(List.of("basedpyright-langserver", "--stdio"));
        assertThat(c.section("python", "python.analysis")).contains(JsonParser.parseString(
                "{\"typeCheckingMode\":\"strict\"}"));
        assertThat(c.section("python", "python.missing")).isEmpty();
        assertThat(c.section("python", "")).isPresent();
        assertThat(c.section("java", "java")).isEmpty();
        assertThat(c.of("python").init()).contains("{\"x\":1}");
        assertThat(c.of("java").off()).isTrue();
        assertThat(c.of("go")).isEqualTo(ServerConfig.Entry.NONE);
        assertThat(read.problems()).containsExactly("go: \"command\" is not a list of words", "rust: not an object");
        assertThat(ServerConfig.parse("").config()).isEqualTo(ServerConfig.EMPTY);
        assertThat(ServerConfig.parse("[]").problems()).containsExactly("not a JSON object");
        assertThat(ServerConfig.parse("{").problems()).hasSize(1);
        assertThat(ServerConfig.parse("{}").problems()).containsExactly("no \"languageServers\" object");
        var none = new LinkedHashMap<String, ServerConfig.Entry>();
        none.put("go", ServerConfig.Entry.NONE);
        assertThat(new ServerConfig(none)).isEqualTo(ServerConfig.EMPTY);
        assertThat(ServerConfig.Entry.NONE.then(new ServerConfig.Entry(Optional.of(List.of("x")), Optional.empty(),
                Optional.empty(), Optional.empty())).command()).contains(List.of("x"));
    }
}
