package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import lotus.studio.domain.lsp.Trust;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;

/**
 * Laws of {@link ProjectFiles}: a folder whose files run nothing asks nothing; a file trusted as it
 * is asks nothing; a file changed since it was trusted is asked about again; trusting what is asked
 * leaves nothing to ask.
 */
class ProjectFilesLawsTest {

  private static final Path ROOT = Path.of("/p/project");

  private static String hook(String command) {
    return "{\"hooks\": {\"PreToolUse\": [{\"matcher\": \"Bash\", \"hooks\":"
        + " [{\"type\": \"command\", \"command\": \""
        + command
        + "\"}]}]}}";
  }

  private static String server(String command) {
    return "{\"mcpServers\": {\"s\": {\"command\": \"" + command + "\"}}}";
  }

  @Provide
  Arbitrary<Map<String, String>> running() {
    var command = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12);
    return Arbitraries.oneOf(
        command.map(c -> Map.of(".claude/settings.json", hook(c))),
        command.map(c -> Map.of(".mcp.json", server(c))),
        command.map(c -> Map.of(".claude/settings.json", hook(c), ".mcp.json", server(c))));
  }

  @Property
  void aFolderWhoseFilesRunNothingAsksNothing(
      @ForAll @AlphaChars @StringLength(max = 20) String model) {
    var texts = Map.of(".claude/settings.json", "{\"model\": \"" + model + "\"}");
    assertThat(ProjectFiles.claude(ROOT, texts, Trust.NONE)).isEmpty();
    assertThat(ProjectFiles.claude(ROOT, Map.of(), Trust.NONE)).isEmpty();
  }

  @Property
  void whatRunsIsAskedUntilTrustedAndNotAfter(@ForAll("running") Map<String, String> texts) {
    var asked = ProjectFiles.claude(ROOT, texts, Trust.NONE);
    assertThat(asked).isNotEmpty();
    var trust = Trust.NONE;
    for (var q : asked) {
      trust = trust.grant(q.source());
    }
    assertThat(ProjectFiles.claude(ROOT, texts, trust)).isEmpty();
  }

  @Property
  void aFileChangedSinceItWasTrustedIsAskedAgain(
      @ForAll @AlphaChars @StringLength(min = 1, max = 12) String before,
      @ForAll @AlphaChars @StringLength(min = 1, max = 12) String after) {
    var was = Map.of(".mcp.json", server(before));
    var trust = Trust.NONE;
    for (var q : ProjectFiles.claude(ROOT, was, Trust.NONE)) {
      trust = trust.grant(q.source());
    }
    var now = ProjectFiles.claude(ROOT, Map.of(".mcp.json", server(after)), trust);
    assertThat(now.isEmpty()).isEqualTo(before.equals(after));
  }

  @Property
  void codexAsksAboutItsServersUntilTrusted(
      @ForAll @AlphaChars @StringLength(min = 1, max = 12) String command) {
    var texts = Map.of(".codex/config.toml", "[mcp_servers.db]\ncommand = \"" + command + "\"\n");
    var asked = ProjectFiles.codex(ROOT, texts, Trust.NONE);
    assertThat(asked).isNotEmpty();
    var trust = Trust.NONE;
    for (var q : asked) {
      trust = trust.grant(q.source());
    }
    assertThat(ProjectFiles.codex(ROOT, texts, trust)).isEmpty();
  }

  @Property
  void theAgentsFilesAreToldFromTheEditors(@ForAll @AlphaChars @StringLength(min = 1) String d) {
    var root = Path.of("/p", d);
    assertThat(ProjectFiles.agents(root.resolve(".claude/settings.json"))).isTrue();
    assertThat(ProjectFiles.agents(root.resolve(".mcp.json"))).isTrue();
    assertThat(ProjectFiles.agents(root.resolve(".codex/config.toml"))).isTrue();
    assertThat(ProjectFiles.agents(root.resolve(".lotuspad/servers.json"))).isFalse();
    assertThat(ProjectFiles.agents(root.resolve(".lotuspad/settings.json"))).isFalse();
  }
}
