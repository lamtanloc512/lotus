package lotus.studio.domain.lsp;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The servers' configuration: it reads back, merges like a monoid, and the later file wins field by
 * field.
 */
public class ServerConfigLawsTest {

  @Provide
  public Arbitrary<ServerConfig> configs() {
    var words =
        Arbitraries.strings()
            .withCharRange('!', '~')
            .withChars("é 日\"\\")
            .ofMinLength(1)
            .ofMaxLength(8);
    var command = words.list().ofMinSize(1).ofMaxSize(3).optional();
    var disabled = Arbitraries.of(true, false).optional();
    var json =
        Arbitraries.maps(
                Arbitraries.of("a", "b", "c"),
                Arbitraries.oneOf(
                    words, Arbitraries.integers().between(-5, 5).map(String::valueOf)))
            .ofMaxSize(3)
            .map(m -> new GsonBuilder().disableHtmlEscaping().create().toJson(m))
            .optional();
    var source = Arbitraries.of(ServerConfig.Source.values()).optional();
    var entry =
        Combinators.combine(command, disabled, json, json, source).as(ServerConfig.Entry::new);
    return Combinators.combine(
            Arbitraries.maps(Arbitraries.of("python", "java", "go", "rust"), entry).ofMaxSize(4),
            Arbitraries.of(true, false).optional())
        .as(ServerConfig::new);
  }

  @Property
  void whatIsRenderedReadsBack(@ForAll("configs") ServerConfig c) {
    var read = ServerConfig.parse(c.render());
    assertThat(read.problems()).isEmpty();
    assertThat(read.config()).isEqualTo(c);
  }

  @Property
  void thenIsAssociative(
      @ForAll("configs") ServerConfig a,
      @ForAll("configs") ServerConfig b,
      @ForAll("configs") ServerConfig c) {
    assertThat(a.then(b).then(c)).isEqualTo(a.then(b.then(c)));
  }

  @Property
  void emptyIsTheUnit(@ForAll("configs") ServerConfig a) {
    assertThat(ServerConfig.EMPTY.then(a)).isEqualTo(a);
    assertThat(a.then(ServerConfig.EMPTY)).isEqualTo(a);
  }

  @Property
  void aFieldTheLaterFileSetsWinsAndTheRestStay(
      @ForAll("configs") ServerConfig a, @ForAll("configs") ServerConfig b) {
    var both = a.then(b);
    for (var language : List.of("python", "java", "go", "rust")) {
      var x = a.of(language);
      var y = b.of(language);
      var z = both.of(language);
      assertThat(z.command()).isEqualTo(y.command().or(x::command));
      assertThat(z.disabled()).isEqualTo(y.disabled().or(x::disabled));
      assertThat(z.settings()).isEqualTo(y.settings().or(x::settings));
      assertThat(z.init()).isEqualTo(y.init().or(x::init));
      assertThat(z.source()).isEqualTo(y.source().or(x::source));
    }
    assertThat(both.autoInstall()).isEqualTo(b.autoInstall().or(a::autoInstall));
  }

  @Property
  void choosingASourceSetsItAndTouchesNothingElse(
      @ForAll("configs") ServerConfig c, @ForAll("sources") ServerConfig.Source source) {
    var chosen = c.withSource("java", source);
    assertThat(chosen.of("java").origin()).isEqualTo(source);
    assertThat(chosen.of("java").command()).isEqualTo(c.of("java").command());
    assertThat(chosen.of("java").settings()).isEqualTo(c.of("java").settings());
    assertThat(chosen.of("go")).isEqualTo(c.of("go"));
    assertThat(chosen.autoInstall()).isEqualTo(c.autoInstall());
    assertThat(ServerConfig.parse(chosen.render()).config()).isEqualTo(chosen);
  }

  @Provide
  Arbitrary<ServerConfig.Source> sources() {
    return Arbitraries.of(ServerConfig.Source.values());
  }

  @Property
  void automaticInstallsAreOnUnlessTheFileSaysNo(
      @ForAll("configs") ServerConfig c, @ForAll boolean on) {
    assertThat(c.withAutoInstall(on).installsByItself()).isEqualTo(on);
    assertThat(ServerConfig.parse(c.withAutoInstall(on).render()).config().installsByItself())
        .isEqualTo(on);
    assertThat(ServerConfig.EMPTY.installsByItself()).isTrue();
  }

  @Example
  void aSourceOtherThanTheThreeIsAProblem() {
    var read =
        ServerConfig.parse(
            """
            {"autoInstall": "yes", "languageServers": {"java": {"source": "managed"}, "go": {"source": "cloud"}}}
            """);
    assertThat(read.config().of("java").origin()).isEqualTo(ServerConfig.Source.MANAGED);
    assertThat(read.config().of("go").origin()).isEqualTo(ServerConfig.Source.AUTO);
    assertThat(read.problems())
        .containsExactly(
            "\"autoInstall\" is not true or false", "go: \"source\" is not auto, path or managed");
    assertThat(ServerConfig.parse("{\"autoInstall\": false}").config().installsByItself())
        .isFalse();
  }

  @Example
  void aFileReadsWithItsSettingsAndProblems() {
    var read =
        ServerConfig.parse(
            """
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
    assertThat(c.section("python", "python.analysis"))
        .contains(JsonParser.parseString("{\"typeCheckingMode\":\"strict\"}"));
    assertThat(c.section("python", "python.missing")).isEmpty();
    assertThat(c.section("python", "")).isPresent();
    assertThat(c.section("java", "java")).isEmpty();
    assertThat(c.of("python").init()).contains("{\"x\":1}");
    assertThat(c.of("java").off()).isTrue();
    assertThat(c.of("go")).isEqualTo(ServerConfig.Entry.NONE);
    assertThat(read.problems())
        .containsExactly("go: \"command\" is not a list of words", "rust: not an object");
    assertThat(ServerConfig.parse("").config()).isEqualTo(ServerConfig.EMPTY);
    assertThat(ServerConfig.parse("[]").problems()).containsExactly("not a JSON object");
    assertThat(ServerConfig.parse("{").problems()).hasSize(1);
    assertThat(ServerConfig.parse("{}").problems())
        .containsExactly("no \"languageServers\" object");
    var none = new LinkedHashMap<String, ServerConfig.Entry>();
    none.put("go", ServerConfig.Entry.NONE);
    assertThat(new ServerConfig(none)).isEqualTo(ServerConfig.EMPTY);
    assertThat(
            ServerConfig.Entry.NONE
                .then(
                    new ServerConfig.Entry(
                        Optional.of(List.of("x")),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty()))
                .command())
        .contains(List.of("x"));
  }

  @Example
  void metalsImportsTheBuildWithNothingSet() {
    assertThat(ServerConfig.EMPTY.section("scala", "metals.autoImportBuilds"))
        .contains(JsonParser.parseString("\"all\""));
    assertThat(ServerConfig.EMPTY.section("python", "")).isEmpty();
  }

  @Property
  void theFilesSettingsWinOverTheDefaultsAndKeepTheRest(
      @ForAll("words") String importing, @ForAll("words") String other) {
    var c =
        ServerConfig.parse(
                "{\"languageServers\": {\"scala\": {\"settings\": {\"metals\": {"
                    + "\"autoImportBuilds\": \""
                    + importing
                    + "\", \"other\": \""
                    + other
                    + "\"}}}}}")
            .config();
    assertThat(c.section("scala", "metals.autoImportBuilds"))
        .contains(JsonParser.parseString("\"" + importing + "\""));
    assertThat(c.section("scala", "metals.other"))
        .contains(JsonParser.parseString("\"" + other + "\""));
    var elsewhere =
        ServerConfig.parse(
                "{\"languageServers\": {\"scala\": {\"settings\": {\"metals\": {"
                    + "\"other\": \""
                    + other
                    + "\"}}}}}")
            .config();
    assertThat(elsewhere.section("scala", "metals.autoImportBuilds"))
        .contains(JsonParser.parseString("\"all\""));
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8);
  }
}
