package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import lotus.agent.Session;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * How a call reads: what a row says after its verb, the host of an address, and a tool whose name
 * says what it did.
 */
class CallsLawsTest {

  @Provide
  Arbitrary<Session.Tool> calls() {
    return Combinators.combine(
            Arbitraries.of(
                "read_file",
                "write_file",
                "edit_file",
                "list_files",
                "grep_files",
                "glob_files",
                "execute",
                "web_fetch",
                "web_search",
                "todo_write",
                "diagnostics"),
            Arbitraries.of("A.java", "src/b/C.java", ""),
            Arbitraries.of(
                "{}",
                "{\"command\":\"make build\\nmake test\"}",
                "{\"pattern\":\"*.java\"}",
                "{\"url\":\"https://example.com/a\"}",
                "{\"query\":\"jqwik\"}",
                "not json"),
            Arbitraries.of(Session.ToolState.values()))
        .as((name, path, input, state) -> new Session.Tool("c", name, input, path, state, ""));
  }

  @Provide
  Arbitrary<String> addresses() {
    var scheme = Arbitraries.of("http", "https", "ftp");
    var user = Arbitraries.of("", "user@", "a:b@");
    var host =
        Arbitraries.strings()
            .withChars("abcdefghijklmnopqrstuvwxyz0123456789")
            .ofMinLength(1)
            .ofMaxLength(10)
            .list()
            .ofMinSize(1)
            .ofMaxSize(3)
            .map(parts -> String.join(".", parts));
    var port = Arbitraries.of("", ":80", ":8080");
    var path = Arbitraries.of("", "/", "/a/b", "?q=1", "#top", "/x?y#z");
    return Combinators.combine(scheme, user, host, port, path)
        .as((s, u, h, p, rest) -> s + "://" + u + h + p + rest);
  }

  @Property
  void whatIsTheLabelAfterItsVerb(@ForAll("calls") Session.Tool tool) {
    var label = Calls.label(tool);
    var what = Calls.what(tool);
    assertThat(label).endsWith(what);
    if (!what.isEmpty()) {
      assertThat(label).isEqualTo(label.substring(0, label.indexOf(' ')) + " " + what);
    }
  }

  @Property
  void theHostIsTheOneAUriReads(@ForAll("addresses") String address) {
    var host = URI.create(address).getHost();
    if (host != null) {
      assertThat(Calls.host(address)).isEqualTo(host);
    }
  }

  @Property
  void aToolWhoseNameSaysItSaysNothingAfterIt(@ForAll("calls") Session.Tool tool) {
    if (!Calls.COMMANDS.contains(tool.name()) && Steps.title(tool).equals(tool.name())) {
      assertThat(Calls.did(tool)).isEmpty();
    }
  }

  @Example
  void anAddressWithoutAHostIsItself() {
    assertThat(Calls.host("not an address")).isEqualTo("not an address");
    assertThat(Calls.host("https://[::1]:8080/a")).isEqualTo("[::1]");
    assertThat(Calls.host("x".repeat(70))).isEqualTo("x".repeat(60) + "…");
  }

  @Example
  void aCommandSaysWhatTheAgentSaidItDoes() {
    var run =
        new Session.Tool(
            "c",
            "execute",
            "{\"command\":\"make build\",\"description\":\"Run the build\"}",
            "",
            Session.ToolState.DONE,
            "");
    assertThat(Calls.did(run)).isEqualTo("Run the build");
    assertThat(Calls.label(run)).isEqualTo("Ran make build");
    assertThat(Calls.running(run)).isEqualTo("Running make build");
  }
}
