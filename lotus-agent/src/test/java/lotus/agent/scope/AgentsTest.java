package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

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
import lotus.agent.FileChange;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/** The real AgentScope agent on a temporary folder, with a scripted model in place of a remote one. */
class AgentsTest {

    private Path root;

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("lotus-agent");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** A model that first asks to edit the file, then says it is done. */
    static Model scripted(String path, String from, String to) {
        var calls = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                if (calls.incrementAndGet() == 1) {
                    var json = "{\"path\":\"" + path + "\",\"old_string\":\"" + from + "\",\"new_string\":\"" + to + "\"}";
                    var edit = ToolUseBlock.builder().id("call_1").name("edit_file")
                            .input(Map.of("path", path, "old_string", from, "new_string", to)).content(json).build();
                    return Flux.just(response(TextBlock.builder().text("Changing the text.").build()), response(edit));
                }
                return Flux.just(response(TextBlock.builder().text("Done.").build()));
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

    private static Session fold(List<AgentEvent> events, Session s) {
        for (var e : events) {
            s = Session.apply(s, e);
        }
        return s;
    }

    @Example
    void askModePausesForTheEditThenAppliesItWhenAllowed() throws IOException {
        try (var agents = new Agents(root, scripted("Greeting.java", "old", "new"))) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say new", Session.Mode.ASK, events::add);
            var s = fold(events, Session.start("s1", Session.Mode.ASK).ask("Say new"));
            assertThat(s.phase()).isEqualTo(Session.Phase.ASKING);
            assertThat(s.asking()).extracting(Session.Tool::name, Session.Tool::path)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple("edit_file", "Greeting.java"));
            assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");

            var more = new ArrayList<AgentEvent>();
            agents.answer("s1", Map.of("call_1", true), Session.Mode.ASK, more::add);
            s = fold(more, s.answered());
            assertThat(s.phase()).isEqualTo(Session.Phase.IDLE);
            assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
            assertThat(s.changes()).containsEntry("Greeting.java", new FileChange("Greeting.java",
                    "class Greeting {\n    String text = \"old\";\n}\n", "class Greeting {\n    String text = \"new\";\n}\n"));
            assertThat(s.items().getLast()).isInstanceOfSatisfying(Session.Reply.class,
                    r -> assertThat(r.text()).isEqualTo("Done."));
        }
    }

    @Example
    void aDeniedEditLeavesTheFileAlone() throws IOException {
        try (var agents = new Agents(root, scripted("Greeting.java", "old", "new"))) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say new", Session.Mode.ASK, events::add);
            agents.answer("s1", Map.of("call_1", false), Session.Mode.ASK, events::add);
            var s = fold(events, Session.start("s1", Session.Mode.ASK).ask("Say new"));
            assertThat(s.items()).anySatisfy(i -> assertThat(i).isInstanceOfSatisfying(Session.Tool.class,
                    t -> assertThat(t.state()).isEqualTo(Session.ToolState.DENIED)));
            assertThat(s.changes()).isEmpty();
            assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
        }
    }

    @Example
    void acceptEditsModeEditsWithoutAsking() throws IOException {
        try (var agents = new Agents(root, scripted("Greeting.java", "old", "new"))) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say new", Session.Mode.ACCEPT_EDITS, events::add);
            assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
            assertThat(events.getLast()).isEqualTo(new AgentEvent.Finished("", false));
            assertThat(Files.readString(root.resolve("Greeting.java"))).contains("\"new\"");
        }
    }

    @Example
    void planModeChangesNothing() throws IOException {
        try (var agents = new Agents(root, scripted("Greeting.java", "old", "new"))) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say new", Session.Mode.PLAN, events::add);
            if (events.stream().anyMatch(e -> e instanceof AgentEvent.Approval)) {
                agents.answer("s1", Map.of(), Session.Mode.PLAN, events::add);
            }
            assertThat(Files.readString(root.resolve("Greeting.java"))).contains("old");
        }
    }

    @Example
    void toolsStayInsideTheFolder() {
        var tools = new ProjectTools(root);
        assertThat(tools.resolve("a/b.txt").startsWith(root)).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tools.resolve("../outside.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Agents.pathOf("{\"path\":\"src/A.java\",\"content\":\"x\"}")).isEqualTo("src/A.java");
        assertThat(Agents.unquote("\"Edited a\\nb\"")).isEqualTo("Edited a\nb");
    }

    /** A model that runs one command, then says it is done. */
    static Model runs(String command) {
        var calls = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                if (calls.incrementAndGet() == 1) {
                    var run = ToolUseBlock.builder().id("call_1").name("execute").input(Map.of("command", command))
                            .content("{\"command\":\"" + command + "\"}").build();
                    return Flux.just(response(run));
                }
                return Flux.just(response(TextBlock.builder().text("Ran it.").build()));
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
    }

    @Example
    void anAllowedCommandRunsWithoutAskingAndOthersAsk() {
        var options = new AgentOptions(20, List.of("echo *"), true);
        try (var agents = new Agents(root, runs("echo hello"), options)) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say hello", Session.Mode.ASK, events::add);
            assertThat(events).noneMatch(e -> e instanceof AgentEvent.Approval);
            assertThat(events).anySatisfy(e -> assertThat(e).isInstanceOfSatisfying(AgentEvent.ToolResult.class,
                    r -> assertThat(r.output()).contains("hello")));
        }
        try (var agents = new Agents(root, runs("echo hello && touch x"), options)) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Say hello", Session.Mode.ASK, events::add);
            assertThat(events).anyMatch(e -> e instanceof AgentEvent.Approval);
        }
    }

    @Example
    void theFoldersAgentsMdJoinsTheInstructionsWhenAsked() throws IOException {
        Files.writeString(root.resolve("AGENTS.md"), "Always run mvn verify.");
        assertThat(Agents.prompt(root, AgentOptions.DEFAULT)).contains("Always run mvn verify.");
        assertThat(Agents.prompt(root, new AgentOptions(60, List.of(), false))).doesNotContain("Always run mvn verify.");
    }
}
