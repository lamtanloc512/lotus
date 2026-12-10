package lotus.studio.infrastructure.setup;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.SetupStore;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;
import lotus.studio.domain.setup.McpDraft;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The setup on a disk: a switch written and read back, an MCP server saved with its secret and
 * removed with it, and the store as the page reads it. A temp folder for Studio's home, another for
 * Claude Code's and Codex's files, and secrets in memory.
 */
class StudioSetupTest {

  private Path home;
  private Path project;
  private Secrets secrets;
  private StudioSetup setup;

  @BeforeEach
  void lay() throws IOException {
    home = Files.createTempDirectory("studio-setup-home");
    project = Files.createTempDirectory("studio-setup-project");
    secrets = Secrets.memory();
    var store = new SetupStore(home, home.resolve("user"), home.resolve("codex"), secrets);
    setup = new StudioSetup(new StudioHome(home), store);
  }

  @AfterEach
  void clean() throws IOException {
    for (var dir : List.of(home, project)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Test
  void aSwitchIsWrittenForEveryProjectOrForThisOneAndReadBack() throws IOException {
    var global =
        setup.write(
            Optional.empty(),
            Item.skill("review"),
            Optional.of(Target.CODEX),
            Optional.of(false),
            false);
    assertThat(global.layers().on(Item.skill("review"), Target.CODEX)).isFalse();
    assertThat(global.layers().on(Item.skill("review"), Target.LOTUS)).isTrue();
    assertThat(Files.readString(home.resolve("setup.json"))).contains("skill:review");

    var project1 =
        setup.write(
            Optional.of(project),
            Item.skill("review"),
            Optional.of(Target.LOTUS),
            Optional.of(false),
            true);
    assertThat(project1.layers().on(Item.skill("review"), Target.LOTUS)).isFalse();
    assertThat(project1.layers().on(Item.skill("review"), Target.CODEX)).isFalse();
    assertThat(setup.read(Optional.empty()).layers().on(Item.skill("review"), Target.LOTUS))
        .isTrue();

    var cleared =
        setup.write(
            Optional.of(project), Item.skill("review"), Optional.empty(), Optional.empty(), true);
    assertThat(cleared.layers().on(Item.skill("review"), Target.LOTUS)).isTrue();
  }

  @Test
  void aServerIsSavedWithItsSecretInTheStoreAndRemovedWithIt() throws IOException {
    var draft =
        McpDraft.EMPTY
            .name("github")
            .command("npx")
            .args("-y @acme/github")
            .rows(List.of(McpRow.secret("GITHUB_TOKEN", "ghp_abcdefghijklmnopqrstuvwxyz012345")));

    var file = setup.save(Optional.of(project), draft, McpScope.USER, Optional.empty());

    assertThat(file).isEqualTo(home.resolve("mcp.json"));
    var written = Files.readString(file);
    assertThat(written).contains("${secret:user/github/GITHUB_TOKEN}").doesNotContain("ghp_");
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN")).isPresent();
    assertThat(setup.read(Optional.of(project)).inventory())
        .anyMatch(e -> e.item().equals(Item.mcp("github")));

    setup.remove(Optional.of(project), "github", McpScope.USER);

    assertThat(Files.readString(file)).doesNotContain("github");
    assertThat(secrets.get(References.SERVICE, "user/github/GITHUB_TOKEN")).isEmpty();
    assertThat(setup.read(Optional.of(project)).inventory())
        .noneMatch(e -> e.item().equals(Item.mcp("github")));
  }

  @Test
  void aServerPutTwiceIsOneAndEditingReplacesIt() throws IOException {
    var draft = McpDraft.EMPTY.name("github").command("npx").args("-y @acme/github");
    setup.save(Optional.of(project), draft, McpScope.USER, Optional.empty());
    var edited =
        setup.save(
            Optional.of(project), draft.command("bunx"), McpScope.USER, Optional.of("github"));

    assertThat(McpServers.parseEither(Files.readString(edited)).servers()).hasSize(1);
    assertThat(McpServers.parseEither(Files.readString(edited)).servers().getFirst().command())
        .isEqualTo("bunx");
  }

  @Test
  void addingAServerUnderATakenNameIsRefusedAndChangesNothing() throws IOException {
    var draft = McpDraft.EMPTY.name("github").command("npx").args("-y @acme/github");
    setup.save(Optional.of(project), draft, McpScope.USER, Optional.empty());
    var before = Files.readString(home.resolve("mcp.json"));

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            setup.save(
                Optional.of(project), draft.command("bunx"), McpScope.USER, Optional.empty()))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("already");
    assertThat(Files.readString(home.resolve("mcp.json"))).isEqualTo(before);
  }

  @Test
  void aProjectServerIsWrittenInItsOwnFileAndCountsForThatFolder() throws IOException {
    var draft = McpDraft.EMPTY.name("db").command("node").args("db.js");
    var file = setup.save(Optional.of(project), draft, McpScope.PROJECT, Optional.empty());

    assertThat(file).isEqualTo(project.resolve(".mcp.json"));
    var here = setup.read(Optional.of(project));
    var elsewhere = setup.read(Optional.empty());
    assertThat(here.inventory()).anyMatch(e -> e.item().equals(Item.mcp("db")));
    assertThat(elsewhere.inventory()).noneMatch(e -> e.item().equals(Item.mcp("db")));
    assertThat(setup.remove(Optional.of(project), "db", McpScope.PROJECT))
        .isEqualTo(project.resolve(".mcp.json"));
  }

  @Test
  void theStoreAsThePageReadsItNamesItsProblemsAndThePlaceSecretsAreKept() {
    Snapshot snapshot = setup.read(Optional.empty());

    assertThat(snapshot.inventory()).isEmpty();
    assertThat(snapshot.problems()).isEmpty();
    assertThat(setup.where()).isEqualTo(secrets.where());
  }

  private static final class McpRow {
    static McpDraft.Row secret(String key, String value) {
      return new McpDraft.Row(key, value, true, true, false);
    }
  }
}
