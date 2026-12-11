package lotus.studio.domain.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.setup.McpScope;
import lotus.api.Result;
import lotus.studio.domain.terminal.Shells;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The dialog's draft laws: a server pasted as the JSON the page writes reads back as itself; saving
 * a secret keeps no value of it in the file; a variable named like a token is kept in the store
 * unless the user says otherwise, and a project's file refuses one that is not; a reference is
 * never a secret; a change of one character is a keystroke and any other change is not.
 */
class McpDraftLawsTest {

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.of("github", "context7", "a.b_c", "x1");
  }

  @Provide
  Arbitrary<List<String>> args() {
    return Arbitraries.of("-y", "@acme/github", "--port", "8080", "a b", "")
        .list()
        .ofMinSize(0)
        .ofMaxSize(4);
  }

  @Property
  void aPastedServerReadsBackAsItself(
      @ForAll("names") String name, @ForAll("args") List<String> args) {
    var s =
        new McpServers.Server(
            name, McpServers.Kind.STDIO, "npx", args, Map.of("A", "b"), "", Map.of());
    var draft = McpDraft.of(s, McpScope.USER);
    var pasted = draft.paste(McpServers.render(List.of(s)));

    assertThat(pasted).isPresent();
    assertThat(pasted.get().server()).isEqualTo(Result.ok(s));
  }

  @Property
  void savingASecretKeepsNoValueOfItInTheFile(@ForAll("names") String name) {
    var draft =
        McpDraft.EMPTY
            .name(name)
            .command("npx")
            .args("-y @acme/github")
            .rows(
                List.of(
                    McpDraft.Row.of("GITHUB_TOKEN", "ghp_abcdefghijklmnopqrstuvwxyz0123456789")));
    var saving = draft.saving(References.Namespace.USER);

    assertThat(saving.secrets()).hasSize(1);
    assertThat(saving.file().env())
        .containsValue(
            References.secret(References.Namespace.USER.secretName(name, "GITHUB_TOKEN")));
    assertThat(saving.file().env().values()).noneMatch(v -> v.contains("ghp_"));
    assertThat(References.has(saving.file())).isTrue();
  }

  @Property
  void aTokenNamedVariableIsKeptInTheStoreUnlessTheUserSaysOtherwise(@ForAll("names") String name) {
    var secret = McpDraft.Row.of("GITHUB_TOKEN", "abc");
    var plain = McpDraft.Row.of("GREETING", "hello");

    assertThat(secret.store()).isTrue();
    assertThat(plain.store()).isFalse();
    assertThat(secret.secret()).isTrue();
    assertThat(plain.secret()).isFalse();
    assertThat(McpDraft.Row.of("TOKEN", "abc").value("${secret:x}").store()).isFalse();
  }

  @Property
  void aProjectsFileRefusesASecretThatStaysInIt(@ForAll("names") String name) {
    var draft =
        McpDraft.EMPTY
            .name(name)
            .command("npx")
            .args("-y @acme/github")
            .rows(
                List.of(
                    new McpDraft.Row(
                        "GITHUB_TOKEN", "ghp_abcdefghijklmnopqrst", false, true, false)))
            .scope(McpScope.PROJECT);

    assertThat(draft.refused("the keychain")).isPresent();
    assertThat(draft.scope(McpScope.USER).refused("the keychain")).isEmpty();
  }

  @Property
  void aReferenceIsNeverASecret() {
    assertThat(McpDraft.looksSecret("GITHUB_TOKEN", "${secret:user/github/GITHUB_TOKEN}"))
        .isFalse();
    assertThat(McpDraft.looksSecret("GITHUB_TOKEN", "")).isTrue();
    assertThat(McpDraft.looksSecret("API_KEY", "sk-abcdefghijklmnopqrst")).isTrue();
    assertThat(McpDraft.looksSecret("NAME", "context7")).isFalse();
  }

  @Property
  void oneCharacterChangedIsAKeystroke(
      @ForAll("names") String before, @ForAll("names") String other) {
    assertThat(McpDraft.keystroke(before, before + "a")).isTrue();
    assertThat(McpDraft.keystroke(before + "a", before)).isTrue();
    assertThat(McpDraft.keystroke(before, before)).isFalse();
    assertThat(McpDraft.keystroke(before, other)).isFalse();
  }

  @Provide
  Arbitrary<String> addresses() {
    return Arbitraries.of(
        "https://mcp.acme.com/mcp",
        "https://mcp.acme.com/sse",
        "http://localhost:8080/mcp?apiKey=x");
  }

  @Property
  void anAddressDecidesHowTheServerIsReached(@ForAll("addresses") String url) {
    var draft = McpDraft.EMPTY.name("acme").transport(McpDraft.Transport.REMOTE).url(url);

    assertThat(draft.kind())
        .isEqualTo(url.endsWith("/sse") ? McpServers.Kind.SSE : McpServers.Kind.HTTP);
    assertThat(draft.server()).isInstanceOf(Result.Ok.class);
    assertThat(McpDraft.host(url)).isIn("mcp.acme.com", "localhost");
  }

  @Property
  void aCommandLineReadsIntoTheFields(@ForAll("names") String name) {
    var read = McpDraft.EMPTY.paste("GITHUB_TOKEN=abc npx -y @acme/" + name);

    assertThat(read).isPresent();
    assertThat(read.get().name()).isEqualTo(name);
    assertThat(read.get().command()).isEqualTo("npx");
    assertThat(read.get().rows()).extracting(McpDraft.Row::key).contains("GITHUB_TOKEN");
  }

  @Property
  void onlyTheFieldsSetChange(@ForAll("names") String name) {
    var draft = McpDraft.EMPTY;
    var changed = draft.name(name).command("npx").args("-y x").url("https://a.b/mcp");

    assertThat(changed.name()).isEqualTo(name);
    assertThat(changed.command()).isEqualTo("npx");
    assertThat(changed.args()).isEqualTo("-y x");
    assertThat(changed.url()).isEqualTo("https://a.b/mcp");
    assertThat(changed.transport()).isEqualTo(draft.transport());
    assertThat(changed.scope()).isEqualTo(draft.scope());
    assertThat(changed.rows()).isEmpty();
  }

  @Provide
  Arbitrary<List<String>> words() {
    return Arbitraries.of("a", "b c", "quote\"d", "it's", "").list().ofMaxSize(4);
  }

  @Property
  void quotingAndReadingBackGivesTheWords(@ForAll("words") List<String> words) {
    assertThat(Shells.words(McpDraft.quote(words))).isEqualTo(words);
  }

  @Property
  void aMaskedValueKeepsNoMoreThanItsLead() {
    assertThat(McpDraft.masked("")).isEmpty();
    assertThat(McpDraft.masked("short")).isEqualTo("••••••••");
    assertThat(McpDraft.masked("ghp_abcdefghijklmnop"))
        .startsWith("ghp_")
        .doesNotContain("abcdefgh");
  }

  @Property
  void aDownloadingCommandSaysSo() {
    assertThat(McpDraft.EMPTY.command("npx").args("-y x").downloads()).isPresent();
    assertThat(McpDraft.EMPTY.command("npx").args("x").downloads()).isEmpty();
    assertThat(McpDraft.EMPTY.command("node").args("server.js").downloads()).isEmpty();
  }

  @Property
  void aNameIsLettersDigitsDotsDashesAndUnderscores() {
    assertThat(McpDraft.nameProblem("")).isPresent();
    assertThat(McpDraft.nameProblem("github")).isEmpty();
    assertThat(McpDraft.nameProblem("a.b_c-d")).isEmpty();
    assertThat(McpDraft.nameProblem("a b")).isPresent();
  }

  @Property
  void aRowWithNoValueAndNoNameIsFineAndAValueWithNoNameIsNot() {
    assertThat(
            McpDraft.EMPTY.name("x").command("npx").rows(List.of(McpDraft.Row.of("", ""))).server())
        .isInstanceOf(Result.Ok.class);
    assertThat(
            McpDraft.EMPTY
                .name("x")
                .command("npx")
                .rows(List.of(McpDraft.Row.of("", "v")))
                .server())
        .isInstanceOf(Result.Err.class);
  }

  @Property
  void theCommandLineMasksSecrets(@ForAll("names") String name) {
    var draft =
        McpDraft.EMPTY
            .name(name)
            .command("npx")
            .args("-y @acme/x --token sk-abcdefghijklmnop")
            .transport(McpDraft.Transport.LOCAL);
    var line = draft.commandLine();

    assertThat(line).contains("••••").doesNotContain("sk-abcdefghijklmnop");
    assertThat(line).startsWith("npx");
  }

  @Provide
  Arbitrary<List<List<String>>> pairs() {
    return Combinators.combine(Arbitraries.of("A", "B"), Arbitraries.of("", "v"))
        .as((k, v) -> List.of(k, v))
        .list()
        .ofMaxSize(3);
  }

  @Property
  void rowsKeepTheirOrderAndTheirValues(@ForAll("pairs") List<List<String>> pairs) {
    var draft = McpDraft.EMPTY;
    for (var p : pairs) {
      draft = draft.rows(append(draft.rows(), McpDraft.Row.of(p.get(0), p.get(1))));
    }
    assertThat(draft.rows()).hasSize(pairs.size());
    for (int i = 0; i < pairs.size(); i++) {
      assertThat(draft.rows().get(i).key()).isEqualTo(pairs.get(i).get(0));
      assertThat(draft.rows().get(i).value()).isEqualTo(pairs.get(i).get(1));
    }
  }

  private static List<McpDraft.Row> append(List<McpDraft.Row> rows, McpDraft.Row row) {
    var out = new ArrayList<>(rows);
    out.add(row);
    return out;
  }
}
