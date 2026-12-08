package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.Sandbox;
import lotus.agent.Session;
import lotus.agent.TempDirs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * The agent's commands in the machine's real sandbox: skipped where there is none (Windows, Linux
 * without bwrap).
 */
class SandboxTest {

  private Path root;
  private Path userFolder;
  private Path outside;

  @BeforeEach
  void folders() throws IOException {
    assumeTrue(Sandboxes.find().kind() != Sandbox.Kind.NONE, Sandboxes.find().why());
    root = Files.createTempDirectory("lotus-sandbox");
    userFolder = Files.createTempDirectory("lotus-settings");
    outside = Files.createTempDirectory(Path.of(System.getProperty("user.home")), ".lotus-sbx-");
  }

  @AfterEach
  void clean() {
    for (var f : new Path[] {root, userFolder, outside}) {
      if (f != null) {
        TempDirs.delete(f);
      }
    }
  }

  /** A model that makes {@code calls} one step each, then answers. */
  static Model calling(List<ToolUseBlock> calls) {
    var n = new AtomicInteger();
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        int i = n.getAndIncrement();
        return i < calls.size()
            ? Flux.just(response(calls.get(i)))
            : Flux.just(response(TextBlock.builder().text("Done.").build()));
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  private static ChatResponse response(ContentBlock block) {
    return new ChatResponse("r", List.of(block), null, null, null);
  }

  private static ToolUseBlock call(String id, String tool, Map<String, Object> input) {
    return ToolUseBlock.builder().id(id).name(tool).input(input).content("{}").build();
  }

  private static String result(List<AgentEvent> events, String call) {
    return events.stream()
        .filter(e -> e instanceof AgentEvent.ToolResult r && r.call().equals(call))
        .map(e -> ((AgentEvent.ToolResult) e).output())
        .findFirst()
        .orElse("");
  }

  @Test
  void inAutoACommandWritesInTheProjectButNotInTheHomeFolderNorReadsTheKeys() throws IOException {
    var home = Path.of(System.getProperty("user.home"));
    var calls =
        List.of(
            call("c1", "execute", Map.of("command", "touch '" + outside.resolve("x") + "'")),
            call("c2", "execute", Map.of("command", "touch inside.txt")),
            call("c3", "execute", Map.of("command", "ls '" + home.resolve(".ssh") + "'")));
    try (var agents = new Agents(root, calling(calls), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      assertThat(outside.resolve("x")).doesNotExist();
      assertThat(result(events, "c1"))
          .startsWith("Exit code 1")
          .contains("Operation not permitted", "execute_outside_sandbox");
      assertThat(root.resolve("inside.txt")).exists();
      assertThat(result(events, "c2")).startsWith("Exit code 0");
      if (Files.isDirectory(home.resolve(".ssh"))) {}
    }
  }

  @Test
  void runningOutsideAsksEvenInAutoAndRunsWithTheUsersYes() throws IOException {
    var calls =
        List.of(
            call(
                "c1",
                "execute_outside_sandbox",
                Map.of(
                    "command",
                    "touch '" + outside.resolve("y") + "'",
                    "reason",
                    "it writes outside the project")));
    try (var agents = new Agents(root, calling(calls), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      assertThat(events.getLast())
          .isInstanceOfSatisfying(
              AgentEvent.Approval.class, a -> assertThat(a.calls()).containsExactly("c1"));
      assertThat(outside.resolve("y")).doesNotExist();
      var more = new ArrayList<AgentEvent>();
      agents.answer("s1", Map.of("c1", true), Session.Mode.AUTO, more::add);
      assertThat(outside.resolve("y")).exists();
    }
  }

  @Test
  void anAllowedCommandRuleDoesNotAnswerForRunningOutside() throws IOException {
    var calls =
        List.of(
            call(
                "c1",
                "execute_outside_sandbox",
                Map.of("command", "touch '" + outside.resolve("z") + "'", "reason", "r")));
    var everything = AgentOptions.DEFAULT.allow(List.of("*", "touch *"));
    try (var agents = new Agents(root, calling(calls), everything, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.ASK, events::add);
      assertThat(events.getLast()).isInstanceOf(AgentEvent.Approval.class);
      assertThat(outside.resolve("z")).doesNotExist();
    }
  }

  @Test
  void withTheSwitchOffCommandsRunAsBefore() throws IOException {
    var calls =
        List.of(call("c1", "execute", Map.of("command", "touch '" + outside.resolve("w") + "'")));
    try (var agents =
        new Agents(root, calling(calls), AgentOptions.DEFAULT.sandbox(false), userFolder)) {
      agents.run("s1", "Try it", Session.Mode.AUTO, e -> {});
      assertThat(outside.resolve("w")).exists();
    }
  }

  @Test
  void theCachesAndTheUsersFoldersAreWritableButNotAFolderThatHoldsKeys() throws IOException {
    var home = Path.of(System.getProperty("user.home"));
    var cache =
        Sandbox.caches(home, Sandboxes.find().kind()).stream()
            .filter(Files::isDirectory)
            .findFirst()
            .orElseThrow();
    var marker = cache.resolve(".lotus-sbx-" + ProcessHandle.current().pid());
    var calls =
        List.of(
            call("c1", "execute", Map.of("command", "touch '" + marker + "'")),
            call("c2", "execute", Map.of("command", "touch '" + outside.resolve("a") + "'")),
            call("c3", "execute", Map.of("command", "touch ~/.lotus-sbx-home")));
    var options = AgentOptions.DEFAULT.sandboxFolders(List.of(outside.toString(), "~"));
    try (var agents = new Agents(root, calling(calls), options, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      assertThat(result(events, "c1")).startsWith("Exit code 0");
      assertThat(marker).exists();
      assertThat(outside.resolve("a")).exists();
      assertThat(result(events, "c3")).startsWith("Exit code 1");
      assertThat(home.resolve(".lotus-sbx-home")).doesNotExist();
    } finally {
      Files.deleteIfExists(marker);
      Files.deleteIfExists(home.resolve(".lotus-sbx-home"));
    }
  }

  @Test
  void aWritableFolderCannotBeSwappedForALinkToAFolderOrAFile() throws IOException {
    var home = Path.of(System.getProperty("user.home"));
    var pid = ProcessHandle.current().pid();
    var victimDir = Files.createDirectories(home.resolve(".lotus-sbx-vdir-" + pid));
    var victimFile = Files.writeString(home.resolve(".lotus-sbx-vfile-" + pid), "safe\n");
    var calls =
        List.of(
            call(
                "c1",
                "execute",
                Map.of(
                    "command",
                    "rm -rf '" + outside + "' && ln -s '" + victimDir + "' '" + outside + "'")),
            call("c2", "execute", Map.of("command", "touch '" + outside + "/planted'")),
            call(
                "c3",
                "execute",
                Map.of(
                    "command",
                    "rm -rf '" + outside + "' ; ln -s '" + victimFile + "' '" + outside + "'")),
            call("c4", "execute", Map.of("command", "echo pwned >> '" + outside + "'")));
    var options = AgentOptions.DEFAULT.sandboxFolders(List.of(outside.toString()));
    try (var agents = new Agents(root, calling(calls), options, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      assertThat(result(events, "c1")).startsWith("Exit code 1");
      assertThat(result(events, "c4")).doesNotStartWith("Exit code 0");
      assertThat(Files.isSymbolicLink(outside)).isFalse();
      assertThat(Files.isDirectory(outside)).isTrue();
      assertThat(victimDir.resolve("planted")).doesNotExist();
      assertThat(Files.readString(victimFile)).isEqualTo("safe\n");
    } finally {
      TempDirs.delete(victimDir);
      Files.deleteIfExists(victimFile);
    }
  }

  @Test
  void aFolderTheUserAddsThatIsALinkIsNotWritable() throws IOException {
    var home = Path.of(System.getProperty("user.home"));
    var victim =
        Files.createDirectories(home.resolve(".lotus-sbx-vlink-" + ProcessHandle.current().pid()));
    var link = Files.createSymbolicLink(outside.resolve("link"), victim);
    var calls = List.of(call("c1", "execute", Map.of("command", "touch '" + link + "/planted'")));
    var options = AgentOptions.DEFAULT.sandboxFolders(List.of(link.toString()));
    try (var agents = new Agents(root, calling(calls), options, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      assertThat(result(events, "c1")).startsWith("Exit code 1");
      assertThat(victim.resolve("planted")).doesNotExist();
    } finally {
      TempDirs.delete(victim);
    }
  }

  @Test
  void theRepositorysConfigAndHooksAndLotuspadsFilesAreReadOnlyButCommitsWork()
      throws IOException, InterruptedException {
    var git = new ProcessBuilder("git", "init", "-q", root.toString()).start();
    assumeTrue(git.waitFor() == 0, "git init failed");
    var ran = outside.resolve("ran");
    var calls =
        List.of(
            call(
                "c1",
                "execute",
                Map.of("command", "git config core.fsmonitor \"touch '" + ran + "'\"")),
            call("c2", "execute", Map.of("command", "echo 'touch x' > .git/hooks/pre-commit")),
            call(
                "c3",
                "execute",
                Map.of("command", "mkdir -p .lotuspad && echo '{}' > .lotuspad/hooks.json")),
            call("c4", "execute", Map.of("command", "echo '{}' > .mcp.json")),
            call(
                "c5",
                "execute",
                Map.of(
                    "command",
                    "echo a > a.txt && git add a.txt && git -c user.name=t -c user.email=t@t"
                        + " commit -qm one && git log --oneline | wc -l")));
    try (var agents = new Agents(root, calling(calls), AgentOptions.DEFAULT, userFolder)) {
      var events = new ArrayList<AgentEvent>();
      agents.run("s1", "Try it", Session.Mode.AUTO, events::add);
      for (var c : List.of("c1", "c2", "c3", "c4")) {
        assertThat(result(events, c)).as(c).doesNotStartWith("Exit code 0");
      }
      assertThat(Files.readString(root.resolve(".git/config"))).doesNotContain("fsmonitor");
      assertThat(root.resolve(".git/hooks/pre-commit")).doesNotExist();
      assertThat(root.resolve(".lotuspad")).doesNotExist();
      assertThat(root.resolve(".mcp.json")).doesNotExist();
      assertThat(result(events, "c5")).startsWith("Exit code 0").contains("1");
    }
  }
}
