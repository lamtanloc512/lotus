package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.infrastructure.lsp.TrustFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ProjectTrust}: a folder's agent files are read from disk and asked about until the record
 * in Studio's folder trusts them as they are; a change on disk asks again.
 */
class ProjectTrustTest {

  @TempDir Path home;
  @TempDir Path root;

  @Test
  void aProjectsServersAreAskedAboutUntilTrustedAsTheyAre() throws IOException {
    var trust = new ProjectTrust(home);
    assertThat(trust.claude(root)).isEmpty();
    var mcp = root.resolve(".mcp.json");
    Files.writeString(mcp, "{\"mcpServers\": {\"s\": {\"command\": \"node\"}}}");
    var asked = trust.claude(root);
    assertThat(asked).hasSize(1);
    TrustFile.grant(home, asked.stream().map(Trust.Question::source).toList());
    assertThat(trust.claude(root)).isEmpty();
    Files.writeString(mcp, "{\"mcpServers\": {\"s\": {\"command\": \"python\"}}}");
    assertThat(trust.claude(root)).hasSize(1);
  }

  @Test
  void codexsFolderIsAskedAboutApart() throws IOException {
    var trust = new ProjectTrust(home);
    Files.createDirectories(root.resolve(".codex"));
    Files.writeString(root.resolve(".codex/config.toml"), "[mcp_servers.db]\ncommand = \"npx\"\n");
    assertThat(trust.codex(root)).hasSize(1);
    assertThat(trust.claude(root)).isEmpty();
  }
}
