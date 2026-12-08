package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lotus.agent.McpServers;
import lotus.agent.Skills;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Assume;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;

/**
 * {@link NewParts}: command lines and addresses read as the server they say; a new part reads back
 * as made.
 */
class NewPartsLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings()
        .withChars("abcxyz019-_.")
        .ofMinLength(1)
        .ofMaxLength(12)
        .map(s -> "a" + s)
        .filter(s -> !s.contains(".."));
  }

  /** Words with blanks, quotes of one kind, and characters a shell would care about. */
  @Provide
  Arbitrary<String> words() {
    return Arbitraries.oneOf(
        Arbitraries.strings().alpha().numeric().withChars("-./@:").ofMinLength(1).ofMaxLength(10),
        Arbitraries.strings().alpha().withChars(" '").ofMinLength(1).ofMaxLength(10),
        Arbitraries.strings().alpha().withChars(" \"").ofMinLength(1).ofMaxLength(10));
  }

  private static String quoted(String word) {
    if (word.contains("\"")) {
      return "'" + word + "'";
    }
    return word.isEmpty() || word.contains(" ") || word.contains("'") ? "\"" + word + "\"" : word;
  }

  @Property
  void aCommandLineReadsBackAsItsProgramArgumentsAndVariables(
      @ForAll("names") String name,
      @ForAll("words") String program,
      @ForAll List<@AlphaChars String> vars,
      @ForAll("wordList") List<String> args) {
    Assume.that(!program.matches("[A-Za-z_][A-Za-z0-9_]*=.*") && !program.startsWith("http"));
    var env = new LinkedHashMap<String, String>();
    for (var v : vars) {
      if (!v.isEmpty()) {
        env.put("V" + v, v.toLowerCase());
      }
    }
    var line = new StringBuilder();
    env.forEach((k, v) -> line.append(k).append('=').append(v).append(' '));
    line.append(quoted(program));
    args.forEach(a -> line.append("  ").append(quoted(a)));
    var read = NewParts.server(name, line.toString());
    assertThat(read)
        .isEqualTo(
            Result.ok(
                new McpServers.Server(
                    name, McpServers.Kind.STDIO, program, args, env, "", Map.of())));
  }

  @Provide
  Arbitrary<List<String>> wordList() {
    return words().list().ofMaxSize(4);
  }

  @Property
  void anAddressReadsAsHttpOrSse(
      @ForAll("names") String name,
      @ForAll @AlphaChars @StringLength(min = 1, max = 12) String host,
      @ForAll boolean sse,
      @ForAll boolean secure) {
    var url = (secure ? "https://" : "http://") + host + ".dev/mcp" + (sse ? "/sse" : "");
    var read = NewParts.server(name, "  " + url + " ");
    assertThat(read)
        .isEqualTo(
            Result.ok(
                new McpServers.Server(
                    name,
                    sse ? McpServers.Kind.SSE : McpServers.Kind.HTTP,
                    "",
                    List.of(),
                    Map.of(),
                    url,
                    Map.of())));
  }

  @Property
  void aNewPartReadsBackWithItsNameAndDescription(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String description) {
    var text = NewParts.text(kind, name, description);
    var about = description.strip().replaceAll("\\s+", " ");
    var expected = about.isEmpty() ? "What " + name + " is for" : about;
    switch (kind) {
      case SKILL -> {
        var s = Skills.skill(name, "SKILL.md", text);
        assertThat(s.name()).isEqualTo(name);
        assertThat(s.description()).isEqualTo(expected);
      }
      case COMMAND -> assertThat(Skills.command(name, text).description()).isEqualTo(expected);
      case AGENT -> {
        var a = Skills.agent(name, text);
        assertThat(a.name()).isEqualTo(name);
        assertThat(a.description()).isEqualTo(expected);
      }
    }
  }

  @Property
  void aPartsFileStaysInItsFolder(@ForAll("names") String name, @ForAll NewParts.Kind kind) {
    var base = Path.of("/home/me/.lotuspad");
    var file = NewParts.file(kind, base, name);
    assertThat(file.normalize()).isEqualTo(file);
    assertThat(file.startsWith(base.resolve(kind.folder))).isTrue();
  }

  @Property
  void aDraftsPromptNamesItsFileAndHoldsTheWishVerbatim(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String wish) {
    var file = NewParts.file(kind, Path.of("/home/me/project/.claude"), name);
    var prompt = NewParts.prompt(kind, name, file, wish);
    assertThat(prompt).contains(file.toString()).contains(wish).contains("one file only");
  }

  @Property
  void aDraftsPromptGivesTheRulesOfItsKind(
      @ForAll("names") String name, @ForAll NewParts.Kind kind, @ForAll String wish) {
    Assume.that(!wish.contains("$ARGUMENTS") && !wish.contains("tools:"));
    var prompt = NewParts.prompt(kind, name, NewParts.file(kind, Path.of("/b"), name), wish);
    switch (kind) {
      case SKILL ->
          assertThat(prompt)
              .contains("SKILL.md", "name: " + name, "description:", "when to use it")
              .doesNotContain("$ARGUMENTS", "tools:");
      case COMMAND ->
          assertThat(prompt).contains("/" + name, "$ARGUMENTS").doesNotContain("tools:");
      case AGENT ->
          assertThat(prompt)
              .contains("name: " + name, "description:", "tools:", "model:")
              .doesNotContain("$ARGUMENTS");
    }
  }

  @Example
  void whatCannotBeAServerSaysWhy() {
    assertThat(NewParts.server("", "npx x")).isInstanceOf(Result.Err.class);
    assertThat(NewParts.server("a b", "npx x")).isInstanceOf(Result.Err.class);
    assertThat(NewParts.server("db", "  ")).isInstanceOf(Result.Err.class);
    assertThat(NewParts.server("db", "TOKEN=1")).isInstanceOf(Result.Err.class);
    assertThat(NewParts.server("db", "https://")).isInstanceOf(Result.Err.class);
    assertThat(NewParts.server("db", "npx -y @modelcontextprotocol/server-github"))
        .isEqualTo(
            Result.ok(
                new McpServers.Server(
                    "db",
                    McpServers.Kind.STDIO,
                    "npx",
                    List.of("-y", "@modelcontextprotocol/server-github"),
                    Map.of(),
                    "",
                    Map.of())));
  }
}
