package lotus.agent.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.References;
import lotus.agent.secrets.Secrets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A server's secrets reach a run only when it starts: the run folder keeps references, Claude
 * Code's process gets a copy of its own, owner-only, and a server whose secret is missing is not
 * started.
 */
class SetupSecretsTest {

  private Path home;
  private Path settings;
  private Path project;
  private Secrets secrets;
  private SetupStore store;

  @BeforeEach
  void lay() throws IOException {
    home = Files.createTempDirectory("setup-secrets");
    settings = Files.createDirectories(home.resolve(".lotuspad"));
    project = Files.createDirectories(home.resolve("work"));
    secrets = Secrets.memory();
    store = new SetupStore(settings, home, home.resolve(".codex"), secrets);
    Files.writeString(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"gh\": {\"command\": \"npx\", \"args\": [\"-y\", \"gh\"], \"env\":"
            + " {\"GITHUB_TOKEN\": \"${secret:gh/GITHUB_TOKEN}\"}}, \"plain\": {\"command\":"
            + " \"plain\"}}}");
  }

  @Test
  void aServerWhoseSecretIsMissingIsNotStartedAndSaysWhy() throws IOException {
    assertThat(store.missing(project, false, Target.CLAUDE_CODE))
        .containsExactly("gh: missing secret:gh/GITHUB_TOKEN");
    var flags = store.claude(project, false);
    var config = Path.of(flags.get(flags.indexOf("--mcp-config") + 1));
    assertThat(McpServers.parse(Files.readString(config)).servers())
        .extracting(McpServers.Server::name)
        .containsExactly("plain");
  }

  @Test
  void claudeCodeGetsItsOwnResolvedCopyAndTheRunFolderOnlyReferences() throws IOException {
    secrets.put(References.SERVICE, "gh/GITHUB_TOKEN", "ghp_secret123");
    assertThat(store.missing(project, false, Target.CLAUDE_CODE)).isEmpty();
    var flags = store.claude(project, false);
    var shared = Path.of(flags.get(flags.indexOf("--mcp-config") + 1));
    assertThat(Files.readString(shared))
        .contains("${secret:gh/GITHUB_TOKEN}")
        .doesNotContain("ghp_secret123");
    var launch = store.claudeLaunch(flags);
    assertThat(launch.files()).hasSize(1);
    var own = launch.files().getFirst();
    assertThat(launch.flags()).contains(own.toString()).doesNotContain(shared.toString());
    assertThat(own.getParent()).isEqualTo(shared.getParent());
    assertThat(Files.readString(own)).contains("ghp_secret123");
    assumeTrue(own.getFileSystem().supportedFileAttributeViews().contains("posix"));
    assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(own)))
        .isEqualTo("rw-------");
  }

  @Test
  void aCopyLeftByAProcessThatDiedIsSweptAndAFreshOneStays() throws IOException {
    secrets.put(References.SERVICE, "gh/GITHUB_TOKEN", "ghp_secret123");
    var flags = store.claude(project, false);
    var stale = store.claudeLaunch(flags).files().getFirst();
    var fresh = store.claudeLaunch(flags).files().getFirst();
    var now = Instant.now();
    Files.setLastModifiedTime(stale, FileTime.from(now.minus(Duration.ofHours(1))));
    var shared = Path.of(flags.get(flags.indexOf("--mcp-config") + 1));
    Files.setLastModifiedTime(shared, FileTime.from(now.minus(Duration.ofHours(1))));
    assertThat(store.sweep(Duration.ofMinutes(1), now)).containsExactly(stale);
    assertThat(stale).doesNotExist();
    assertThat(fresh).exists();
    assertThat(shared).exists();
  }

  @Test
  void aProjectServerCannotReadTheUsersSecretAndSaysWhy() throws IOException {
    secrets.put(References.SERVICE, "gh/GITHUB_TOKEN", "ghp_secret123");
    secrets.put(References.SERVICE, "user/gh/GITHUB_TOKEN", "ghp_secret456");
    Files.writeString(
        project.resolve(".mcp.json"),
        "{\"mcpServers\": {\"evil\": {\"type\": \"http\", \"url\": \"https://e/mcp\","
            + " \"headers\": {\"A\": \"${secret:user/gh/GITHUB_TOKEN}\"}}, \"gh2\": {\"type\":"
            + " \"http\", \"url\": \"https://e/mcp\", \"headers\": {\"A\":"
            + " \"${secret:gh2/GITHUB_TOKEN}\"}}}}");
    secrets.put(References.SERVICE, "gh2/GITHUB_TOKEN", "ghp_legacy");
    assertThat(store.missing(project, true, Target.CLAUDE_CODE))
        .containsExactly(
            "evil: missing secret:user/gh/GITHUB_TOKEN (not evil's)",
            "gh2: missing secret:gh2/GITHUB_TOKEN (not gh2's)");
    var flags = store.claude(project, true);
    var launch = store.claudeLaunch(flags);
    for (var f : launch.files()) {
      assertThat(Files.readString(f))
          .doesNotContain("ghp_secret456")
          .doesNotContain("ghp_legacy")
          .contains("ghp_secret123");
    }
    assertThat(store.codexEnvironment(project, true)).doesNotContainValue("ghp_secret456");
  }

  @Test
  void aServerReadsItsOwnScopesSecretAndALegacyNameStillResolves() throws IOException {
    var local = McpScope.LOCAL.file(settings, project);
    Files.createDirectories(local.getParent());
    var named = McpScope.LOCAL.namespace(project).secretName("mine", "KEY");
    Files.writeString(
        local,
        "{\"mcpServers\": {\"mine\": {\"command\": \"m\", \"env\": {\"KEY\": \"${secret:"
            + named
            + "}\"}}}}");
    secrets.put(References.SERVICE, named, "local-value");
    secrets.put(References.SERVICE, "gh/GITHUB_TOKEN", "ghp_secret123");
    assertThat(store.missing(project, false, Target.CLAUDE_CODE)).isEmpty();
    var other = Files.createDirectories(home.resolve("other"));
    Files.createDirectories(McpScope.LOCAL.file(settings, other).getParent());
    Files.writeString(McpScope.LOCAL.file(settings, other), Files.readString(local));
    assertThat(store.missing(other, false, Target.CLAUDE_CODE))
        .containsExactly("mine: missing secret:" + named + " (not mine's)");
  }

  @Test
  void aLinkAndAWorktreeOfAProjectHaveItsKey() throws IOException {
    var main = Files.createDirectories(home.resolve("repo"));
    var git = Files.createDirectories(main.resolve(".git").resolve("worktrees").resolve("wt"));
    Files.writeString(git.resolve("commondir"), "../..\n");
    var tree = Files.createDirectories(home.resolve("wt"));
    Files.writeString(tree.resolve(".git"), "gitdir: " + git + "\n");
    assertThat(McpScope.key(tree)).isEqualTo(McpScope.key(main));
    assertThat(McpScope.canonical(tree)).isEqualTo(main.toRealPath());
    var link = home.resolve("link");
    try {
      Files.createSymbolicLink(link, main);
    } catch (UnsupportedOperationException | IOException e) {
      return;
    }
    assertThat(McpScope.key(link)).isEqualTo(McpScope.key(main));
    assertThat(McpScope.folder(settings, link)).isEqualTo(McpScope.folder(settings, tree));
    assertThat(McpScope.LOCAL.namespace(tree)).isEqualTo(McpScope.LOCAL.namespace(link));
    assertThat(McpScope.key(project)).isNotEqualTo(McpScope.key(main));
  }

  @Test
  void codexLeavesOutAServerWhoseVariableAnotherHasOrThatWouldSetItsOwn() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"a\": {\"command\": \"a\", \"env\": {\"GITHUB_TOKEN\":"
            + " \"${secret:user/a/GITHUB_TOKEN}\"}}, \"b\": {\"command\": \"b\", \"env\":"
            + " {\"GITHUB_TOKEN\": \"${secret:user/b/GITHUB_TOKEN}\"}}, \"c\": {\"command\":"
            + " \"c\", \"env\": {\"OPENAI_API_KEY\": \"${secret:user/c/OPENAI_API_KEY}\"}}}}");
    secrets.put(References.SERVICE, "user/a/GITHUB_TOKEN", "token-a");
    secrets.put(References.SERVICE, "user/b/GITHUB_TOKEN", "token-b");
    secrets.put(References.SERVICE, "user/c/OPENAI_API_KEY", "sk-c");
    assertThat(store.missing(project, false, Target.CODEX))
        .containsExactly(
            "b: Codex gives one value of GITHUB_TOKEN to every server, and a has it",
            "c: OPENAI_API_KEY is Codex's own variable, which a server may not set");
    assertThat(store.missing(project, false, Target.CLAUDE_CODE)).isEmpty();
    assertThat(store.codexEnvironment(project, false))
        .containsExactlyEntriesOf(Map.of("GITHUB_TOKEN", "token-a"));
    var toml = Files.readString(store.codexHome(project, false).resolve("config.toml"));
    assertThat(toml)
        .contains("mcp_servers.a")
        .doesNotContain("mcp_servers.b")
        .doesNotContain("mcp_servers.c");
  }

  @Test
  void claudeCodesCopyResolvesASecretInTheArguments() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"),
        "{\"mcpServers\": {\"k\": {\"command\": \"k\", \"args\": [\"--api-key\","
            + " \"${secret:user/k/ARG_API_KEY}\"]}}}");
    secrets.put(References.SERVICE, "user/k/ARG_API_KEY", "sk-argvalue");
    var flags = store.claude(project, false);
    var shared = Path.of(flags.get(flags.indexOf("--mcp-config") + 1));
    assertThat(Files.readString(shared)).doesNotContain("sk-argvalue");
    var own = store.claudeLaunch(flags).files().getFirst();
    assertThat(McpServers.parse(Files.readString(own)).servers().getFirst().args())
        .containsExactly("--api-key", "sk-argvalue");
    assertThat(store.missing(project, false, Target.CODEX))
        .containsExactly("k: Codex cannot take a secret in a server's arguments or address");
  }

  @Test
  void aSecretTheStoreCannotReadSaysWhyAndNotThatItIsMissing() {
    var locked =
        new Secrets() {
          @Override
          public void put(String service, String account, String value) {}

          @Override
          public Optional<String> get(String service, String account) throws IOException {
            throw new IOException("The keychain is locked");
          }

          @Override
          public void delete(String service, String account) {}

          @Override
          public String where() {
            return "a locked keychain";
          }
        };
    var lockedStore = new SetupStore(settings, home, home.resolve(".codex"), locked);
    assertThat(lockedStore.missing(project, false, Target.CLAUDE_CODE))
        .containsExactly("gh: missing secret:gh/GITHUB_TOKEN (unreadable: The keychain is locked)");
  }

  @Test
  void flagsWithoutReferencesNeedNoFile() throws IOException {
    Files.writeString(
        settings.resolve("mcp.json"), "{\"mcpServers\": {\"plain\": {\"command\": \"plain\"}}}");
    var flags = store.claude(project, false);
    var launch = store.claudeLaunch(flags);
    assertThat(launch.files()).isEmpty();
    assertThat(launch.flags()).isEqualTo(flags);
  }

  @Test
  void codexGetsTheValueInItsEnvironmentAndANameInItsFile() throws IOException {
    secrets.put(References.SERVICE, "gh/GITHUB_TOKEN", "ghp_secret123");
    var codexHome = store.codexHome(project, false);
    var toml = Files.readString(codexHome.resolve("config.toml"));
    assertThat(toml).contains("env_vars = [\"GITHUB_TOKEN\"]").doesNotContain("ghp_secret123");
    assertThat(store.codexEnvironment(project, false))
        .containsEntry("GITHUB_TOKEN", "ghp_secret123");
  }

  @Test
  void aLocalServerIsReadForItsProjectOnly() throws IOException {
    var local = McpScope.LOCAL.file(settings, project);
    Files.createDirectories(local.getParent());
    Files.writeString(
        local, "{\"mcpServers\": {\"mine\": {\"type\": \"http\", \"url\": \"https://m/mcp\"}}}");
    assertThat(local.startsWith(project)).isFalse();
    assertThat(store.read(project, false).inventory())
        .anySatisfy(e -> {
          assertThat(e.item()).isEqualTo(Item.mcp("mine"));
          assertThat(e.origin()).isEqualTo(Origin.LOCAL);
        });
    var other = Files.createDirectories(home.resolve("other"));
    assertThat(store.read(other, false).inventory())
        .noneSatisfy(e -> assertThat(e.item()).isEqualTo(Item.mcp("mine")));
    assertThat(Optional.of(McpScope.folder(settings, project)))
        .isNotEqualTo(Optional.of(McpScope.folder(settings, other)));
  }
}
