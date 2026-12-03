package lotus.agent.codex;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** Codex through its app server, which stops to ask: a stand-in server in Python answers the protocol. */
class CodexServerTest {

    Path dir;
    Path root;
    CodexServer server;

    @BeforeTry
    void fakeServer() throws IOException {
        dir = Files.createTempDirectory("codex-server");
        root = Files.createDirectory(dir.resolve("project"));
        var script = dir.resolve("fake_codex_app_server.py");
        try (var in = getClass().getResourceAsStream("/fake_codex_app_server.py")) {
            Files.write(script, in.readAllBytes());
        }
        var codex = dir.resolve("codex");
        Files.writeString(codex, "#!/bin/sh\nexec python3 -u \"" + script + "\"\n");
        Files.setPosixFilePermissions(codex, PosixFilePermissions.fromString("rwx------"));
        server = new CodexServer(new Codex(codex));
    }

    @AfterTry
    void clean() throws IOException {
        server.close();
        try (var files = Files.walk(dir)) {
            for (var f : files.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(f);
            }
        }
    }

    private List<AgentEvent> run(String request, java.util.function.Predicate<lotus.agent.Permissions.Call> allowed) {
        var events = new ArrayList<AgentEvent>();
        server.run(root, "s1", request, Session.Mode.ASK, "", "low", allowed, events::add);
        return events;
    }

    @Example
    void aCommandWaitsForTheUsersYesAndThenRuns() throws IOException {
        var events = run("run it", c -> false);
        assertThat(events).contains(new AgentEvent.ToolCall("c1", "execute", "{\"command\":\"touch made.txt\"}", ""));
        assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("c1")));
        assertThat(root.resolve("made.txt")).doesNotExist();

        var after = new ArrayList<AgentEvent>();
        server.answer("s1", Map.of("c1", true), after::add);
        assertThat(root.resolve("made.txt")).exists();
        assertThat(after).contains(new AgentEvent.ToolResult("c1", "ok", AgentEvent.Outcome.DONE),
                new AgentEvent.FileChanged("made.txt", "", "made\n"), new AgentEvent.Text("m1", "hello"),
                new AgentEvent.Usage(13, 2, 3, 1000));
        assertThat(after.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }

    @Example
    void aCommandTheUsersRulesAllowRunsWithoutAsking() {
        var events = run("run it", c -> c.tool().equals("execute") && c.command().equals("touch made.txt"));
        assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
        assertThat(root.resolve("made.txt")).exists();
        assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }

    @Example
    void aRefusedPatchLeavesTheFileAndAnAcceptedOneShowsItsDiff() throws IOException {
        Files.writeString(root.resolve("a.txt"), "before\n");
        var events = run("edit a", c -> false);
        assertThat(events).contains(new AgentEvent.ToolCall("p1", "edit_file", "{\"path\":\"a.txt\"}", "a.txt"));
        assertThat(events.getLast()).isEqualTo(new AgentEvent.Approval("s1", List.of("p1")));
        var refused = new ArrayList<AgentEvent>();
        server.answer("s1", Map.of("p1", false), refused::add);
        assertThat(refused).contains(new AgentEvent.ToolResult("p1", "The user said no.", AgentEvent.Outcome.DENIED));
        assertThat(refused).noneMatch(e -> e instanceof AgentEvent.FileChanged);
        assertThat(Files.readString(root.resolve("a.txt"))).isEqualTo("before\n");

        run("edit a again", c -> false);
        var accepted = new ArrayList<AgentEvent>();
        server.answer("s1", Map.of("p1", true), accepted::add);
        assertThat(accepted).contains(new AgentEvent.FileChanged("a.txt", "before\n", "after\n"));
        assertThat(accepted.getLast()).isEqualTo(new AgentEvent.Finished("", false));
    }

    @Example
    void anEditTheRulesAllowIsAppliedWithoutAsking() throws IOException {
        Files.writeString(root.resolve("a.txt"), "before\n");
        var events = run("edit a", c -> c.tool().equals("edit_file") && c.path().equals("a.txt"));
        assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
        assertThat(events).contains(new AgentEvent.FileChanged("a.txt", "before\n", "after\n"));
    }

    @Example
    void stoppingWhileItAsksEndsTheTurnAndTheNextRequestRuns() {
        run("run it", c -> false);
        server.stop("s1");
        var next = run("say hello", c -> false);
        assertThat(next).contains(new AgentEvent.Text("m2", "hello"));
        assertThat(next.getLast()).isEqualTo(new AgentEvent.Finished("", false));
        assertThat(root.resolve("made.txt")).doesNotExist();
    }

    @Example
    void anAppServerThatCannotStartIsReported() throws IOException {
        var gone = new CodexServer(new Codex(dir.resolve("missing")));
        var events = new ArrayList<AgentEvent>();
        gone.run(root, "s1", "hi", Session.Mode.ASK, "", "low", c -> false, events::add);
        assertThat(events).hasSize(1);
        assertThat(events.getFirst()).isInstanceOfSatisfying(AgentEvent.Finished.class,
                f -> assertThat(f.error()).startsWith("Codex: "));
    }

    /** Any message, of any shape, reads without throwing; another thread's say nothing. */
    @Property
    void anyMessageReadsWithoutThrowing(@ForAll String text) throws IOException {
        var json = new ObjectMapper();
        assertThat(AppServerEvents.read(json.createObjectNode().put("method", text), "th1")).isNotNull();
        var other = json.readTree("{\"method\":\"item/agentMessage/delta\",\"params\":{\"threadId\":\"other\","
                + "\"itemId\":\"m\",\"delta\":" + json.writeValueAsString(text) + "}}");
        assertThat(AppServerEvents.read(other, "th1")).isEmpty();
    }

    @Example
    void thePlanAndAFailedTurnRead() throws IOException {
        var json = new ObjectMapper();
        assertThat(AppServerEvents.read(json.readTree("{\"method\":\"turn/plan/updated\",\"params\":{\"threadId\":\"th1\","
                + "\"plan\":[{\"step\":\"Read\",\"status\":\"completed\"},{\"step\":\"Write\",\"status\":\"inProgress\"}]}}"),
                "th1")).containsExactly(new AppServerEvents.Agent(new AgentEvent.Todos(List.of(
                new lotus.agent.Todo("Read", lotus.agent.Todo.State.DONE),
                new lotus.agent.Todo("Write", lotus.agent.Todo.State.ACTIVE)))));
        assertThat(AppServerEvents.read(json.readTree("{\"method\":\"turn/completed\",\"params\":{\"threadId\":\"th1\","
                + "\"turn\":{\"id\":\"t1\",\"status\":\"failed\",\"error\":{\"message\":\"quota\"}}}}"), "th1"))
                .containsExactly(new AppServerEvents.Failed("quota", false));
    }
}
