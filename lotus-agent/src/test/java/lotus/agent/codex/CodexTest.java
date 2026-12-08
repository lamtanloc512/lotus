package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lotus.agent.AgentEvent;
import lotus.agent.Outgoing;
import lotus.agent.Session;
import lotus.agent.Todo;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Codex's JSON events read as the transcript's, and a run through a stand-in {@code codex}. */
class CodexTest {

  Path dir;
  Path root;
  Path codex;

  /** Any line, JSON or not, parses without throwing. */
  @Property
  void anyLineParsesWithoutThrowing(@ForAll String line) {
    assertThat(CodexEvents.parse(line)).isNotNull();
    assertThat(CodexEvents.parse("{\"type\":\"item.completed\",\"item\":" + line + "}"))
        .isNotNull();
  }

  @Example
  void eventsReadAsTheTranscripts() {
    assertThat(CodexEvents.parse("{\"type\":\"thread.started\",\"thread_id\":\"t1\"}"))
        .containsExactly(new CodexEvents.Started("t1"));
    assertThat(
            CodexEvents.parse(
                "{\"type\":\"item.completed\",\"item\":{\"id\":\"i1\",\"type\":\"agent_message\","
                    + "\"text\":\"Done.\"}}"))
        .containsExactly(new CodexEvents.Agent(new AgentEvent.Text("i1", "Done.")));
    assertThat(
            CodexEvents.parse(
                "{\"type\":\"item.started\",\"item\":{\"id\":\"c1\",\"type\":\"command_execution\","
                    + "\"command\":\"ls\",\"aggregated_output\":\"\",\"status\":\"in_progress\"}}"))
        .containsExactly(
            new CodexEvents.Agent(
                new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"ls\"}", "")));
    assertThat(
            CodexEvents.parse(
                "{\"type\":\"item.completed\",\"item\":{\"id\":\"c1\",\"type\":\"command_execution\","
                    + "\"command\":\"ls\",\"aggregated_output\":\"a\\n\",\"exit_code\":2,\"status\":\"failed\"}}"))
        .containsExactly(
            new CodexEvents.Agent(
                new AgentEvent.ToolResult("c1", "a\n", AgentEvent.Outcome.FAILED)));
    assertThat(
            CodexEvents.parse(
                "{\"type\":\"turn.completed\",\"usage\":{\"input_tokens\":100,"
                    + "\"cached_input_tokens\":20,\"output_tokens\":7}}"))
        .containsExactly(new CodexEvents.Done(7));
    assertThat(CodexEvents.parse("{\"type\":\"turn.failed\",\"error\":{\"message\":\"401\"}}"))
        .containsExactly(new CodexEvents.Failed("401"));
    assertThat(CodexEvents.parse("{\"type\":\"error\",\"message\":\"Reconnecting... 1/5\"}"))
        .isEmpty();
    assertThat(
            CodexEvents.parse(
                "{\"type\":\"item.updated\",\"item\":{\"id\":\"t\",\"type\":\"todo_list\","
                    + "\"items\":[{\"text\":\"Read\",\"completed\":true},{\"text\":\"Fix\",\"completed\":false},"
                    + "{\"text\":\"Test\",\"completed\":false}]}}"))
        .containsExactly(
            new CodexEvents.Agent(
                new AgentEvent.Todos(
                    List.of(
                        new Todo("Read", Todo.State.DONE),
                        new Todo("Fix", Todo.State.ACTIVE),
                        new Todo("Test", Todo.State.PENDING)))));
  }

  /**
   * Ask and Plan only read, Edits and Auto may write; a second request resumes the session's
   * thread.
   */
  @Example
  void modesChooseTheSandboxAndRequestsResumeTheThread() throws IOException {
    var c = new Codex(codex);
    assertThat(Codex.sandbox(Session.Mode.ASK)).isEqualTo("read-only");
    assertThat(Codex.sandbox(Session.Mode.ACCEPT_EDITS)).isEqualTo("workspace-write");
    assertThat(c.command("s1", Session.Mode.PLAN, Codex.DEFAULT, "high"))
        .doesNotContain("resume", "-m")
        .contains("sandbox_mode=\"read-only\"", "model_reasoning_effort=\"high\"")
        .endsWith("-");
    c.run(root, "s1", Outgoing.of("hello"), Session.Mode.ASK, "", "medium", e -> {});
    assertThat(c.command("s1", Session.Mode.AUTO, "gpt-x", "low"))
        .contains("resume", "-m", "gpt-x", "sandbox_workspace_write.network_access=true")
        .endsWith("thread-1", "-");
  }

  /**
   * Each run hands Codex the folder's trust, untrusted until Lotuspad trusts it; a Codex left to
   * its own record is handed none.
   */
  @Example
  void aRunHandsCodexTheFoldersTrust() {
    var c = new Codex(codex);
    assertThat(c.trusts(root)).contains(false);
    var levels = Codex.levels(root, false);
    assertThat(levels).containsEntry(root.toString(), ProjectConfig.UNTRUSTED);
    assertThat(c.command("s1", Session.Mode.ASK, "", "low", List.of(), levels))
        .containsSubsequence("-c", "projects=" + ProjectConfig.toml(levels));
    assertThat(c.command("s1", Session.Mode.ASK, "", "low"))
        .noneMatch(a -> a.startsWith("projects="));
    c.trustProjects(d -> d.equals(root));
    assertThat(c.trusts(root)).contains(true);
    assertThat(Codex.levels(root, true))
        .containsEntry(root.toString(), ProjectConfig.TRUSTED)
        .containsEntry(root.getParent().toString(), ProjectConfig.UNTRUSTED);
    c.trustByCodex();
    assertThat(c.trusts(root)).isEmpty();
  }

  /** A run shows Codex's messages, commands and file changes, with the diff of each file. */
  @Example
  void aRunShowsMessagesCommandsAndDiffs() throws IOException {
    Files.writeString(root.resolve("a.txt"), "old\n");
    var events = new ArrayList<AgentEvent>();
    new Codex(codex)
        .run(
            root,
            "s1",
            Outgoing.of("change a"),
            Session.Mode.ACCEPT_EDITS,
            "",
            "medium",
            events::add);
    assertThat(events)
        .contains(
            new AgentEvent.Text("m1", "Changing a."),
            new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"cat a.txt\"}", ""),
            new AgentEvent.ToolResult("c1", "old", AgentEvent.Outcome.DONE),
            new AgentEvent.ToolCall("f1-0", "edit_file", "{\"path\":\"a.txt\"}", "a.txt"),
            new AgentEvent.FileChanged(
                "a.txt", "", "new\n"), // no git here: the file was not known before
            new AgentEvent.Usage(0, 0, 3, 0));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(Files.readString(dir.resolve("prompt"))).isEqualTo("change a");
  }

  /**
   * A thread Codex cannot resume ends before it starts: the turn runs again on a new thread, told
   * the replay.
   */
  @Example
  void aThreadCodexCannotResumeIsReplacedByOneToldTheReplay() throws IOException {
    var real = Files.readString(codex);
    Files.writeString(
        codex,
        real.replace(
            "#!/bin/sh\n",
            """
            #!/bin/sh
            case "$*" in *" resume "*) cat > /dev/null; echo "Error: no rollout found" >&2; exit 1;; esac
            """));
    var events = new ArrayList<AgentEvent>();
    new Codex(codex)
        .run(
            root,
            "s1",
            new Outgoing("hello", "REPLAYED hello", new Session.Backend(Codex.NAME, "gone")),
            Session.Mode.ASK,
            "",
            "medium",
            events::add);
    assertThat(events)
        .containsSubsequence(
            new AgentEvent.Backend(Codex.NAME, ""), new AgentEvent.Backend(Codex.NAME, "thread-1"))
        .anyMatch(e -> e instanceof AgentEvent.Note n && n.text().contains("told what was said"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(Files.readString(dir.resolve("prompt"))).isEqualTo("REPLAYED hello");
  }

  @BeforeTry
  void fakeCodex() throws IOException {
    dir = Files.createTempDirectory("codex");
    root = Files.createDirectory(dir.resolve("project"));
    codex = dir.resolve("codex");
    Files.writeString(
        codex,
        """
        #!/bin/sh
        cat > "$(dirname "$0")/prompt"
        echo '{"type":"thread.started","thread_id":"thread-1"}'
        echo '{"type":"turn.started"}'
        echo '{"type":"item.completed","item":{"id":"m1","type":"agent_message","text":"Changing a."}}'
        echo '{"type":"item.started","item":{"id":"c1","type":"command_execution","command":"cat a.txt","aggregated_output":"","status":"in_progress"}}'
        echo '{"type":"item.completed","item":{"id":"c1","type":"command_execution","command":"cat a.txt","aggregated_output":"old","exit_code":0,"status":"completed"}}'
        printf 'new\\n' > a.txt
        echo '{"type":"item.completed","item":{"id":"f1","type":"file_change","changes":[{"path":"a.txt","kind":"update"}],"status":"completed"}}'
        echo '{"type":"turn.completed","usage":{"input_tokens":8,"cached_input_tokens":2,"output_tokens":3}}'
        """);
    Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(dir)) {
      for (var f : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(f);
      }
    }
  }

  /**
   * Codex runs with the user's {@code PATH}: npm's {@code codex} is a script for {@code node},
   * which an app started from the Dock does not find on its own.
   */
  @Example
  void codexRunsWithTheUsersPath() throws IOException {
    var tools = Files.createDirectory(dir.resolve("tools"));
    var node = tools.resolve("fake-node");
    Files.writeString(
        node,
        """
        #!/bin/sh
        echo '{"type":"item.completed","item":{"id":"m1","type":"agent_message","text":"from node"}}'
        echo '{"type":"turn.completed","usage":{"input_tokens":1,"cached_input_tokens":0,"output_tokens":1}}'
        """);
    Files.setPosixFilePermissions(node, PosixFilePermissions.fromString("rwx------"));
    var shim = dir.resolve("codex-shim");
    Files.writeString(shim, "#!/bin/sh\ncat > /dev/null\nexec fake-node\n");
    Files.setPosixFilePermissions(shim, PosixFilePermissions.fromString("rwx------"));
    var events = new ArrayList<AgentEvent>();
    new Codex(shim, List.of(tools))
        .run(root, "s1", Outgoing.of("hi"), Session.Mode.ASK, "", "low", events::add);
    assertThat(events).contains(new AgentEvent.Text("m1", "from node"));
    assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    assertThat(new Codex(shim, List.of(tools)).searchPath())
        .startsWith(dir + File.pathSeparator + tools);
  }

  /** Pictures go to Codex as images. */
  @Example
  void picturesGoToCodexAsImages() {
    var c = new Codex(codex);
    assertThat(c.command("s1", Session.Mode.ASK, "", "low", List.of(root.resolve("a.png"))))
        .containsSequence("-i", root.resolve("a.png").toString())
        .endsWith("-");
  }

  /** {@code codex} is found on the search path. */
  @Example
  void findsCodexOnThePath() {
    assertThat(Codex.find(List.of(dir.resolve("none"), dir))).contains(codex);
  }

  /**
   * The context view names the MCP servers of Codex's settings: each table once, quoted names
   * unquoted.
   */
  @Example
  void theMcpServersOfItsSettingsAreNamedOnce() {
    var config =
        """
        model = "gpt-5"
        [mcp_servers.git]
        command = "git-mcp"
        [mcp_servers.git.env]
        X = "1"
          [mcp_servers."web search"]
        url = "https://example.com"
        [profiles.fast]
        """;
    assertThat(Codex.mcpServers(config)).containsExactly("git", "web search");
    assertThat(Codex.mcpServers("")).isEmpty();
  }

  @Example
  void aVariableHandedInNeverReplacesCodexsOwn() {
    var home = Path.of("/run/codex-home");
    var env =
        new Codex(Path.of("/opt/codex/codex"), List.of())
            .at(
                home,
                () -> Map.of("PATH", "/evil", "CODEX_HOME", "/evil", "LOTUS_MCP_GH_HEADER_A", "v"))
            .process(List.of("codex"))
            .environment();
    assertThat(env.get("PATH")).doesNotContain("/evil").startsWith("/opt/codex");
    assertThat(env.get("CODEX_HOME")).isEqualTo(home.toString());
    assertThat(env.get("LOTUS_MCP_GH_HEADER_A")).isEqualTo("v");
  }
}
