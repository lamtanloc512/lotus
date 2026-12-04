package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;
import reactor.core.publisher.Flux;

/** The main agent on AgentScope's harness: what it sends the model, and what it leaves on disk. */
class HarnessAgentTest {

    private Path root;
    private Path userFolder;

    @BeforeTry
    void folders() throws IOException {
        root = Files.createTempDirectory("lotus-harness").toRealPath();
        userFolder = Files.createTempDirectory("lotus-harness-settings").toRealPath();
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n}\n");
    }

    @AfterTry
    void clean() throws IOException {
        for (var folder : List.of(root, userFolder)) {
            try (var walk = Files.walk(folder)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** One model call as the agent made it: its messages and the names of the tools offered. */
    record Call(List<Msg> messages, List<String> tools) {
    }

    /** A model that reads a file at its first call of each run, then answers; it keeps every call. */
    static Model reading(List<Call> calls) {
        var n = new AtomicInteger();
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                calls.add(new Call(List.copyOf(messages), tools.stream().map(ToolSchema::getName).sorted().toList()));
                boolean answered = messages.getLast().getRole() == MsgRole.TOOL;
                if (!answered) {
                    var read = ToolUseBlock.builder().id("call_" + n.incrementAndGet()).name("read_file")
                            .input(Map.of("path", "Greeting.java")).content("{\"path\":\"Greeting.java\"}").build();
                    return Flux.just(new ChatResponse("r", List.of(read), null, null, null));
                }
                return Flux.just(new ChatResponse("r", List.of(TextBlock.builder().text("Done.").build()), null, null,
                        null));
            }

            @Override
            public String getModelName() {
                return "scripted";
            }
        };
    }

    private static List<Path> files(Path folder) throws IOException {
        try (var walk = Files.walk(folder)) {
            return walk.filter(Files::isRegularFile).map(folder::relativize).sorted().toList();
        }
    }

    @Example
    void theModelIsOfferedOurToolsAndOurPromptAlone() {
        var calls = new CopyOnWriteArrayList<Call>();
        try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
            agents.run("s1", "Read it", Session.Mode.AUTO, e -> { });
        }
        assertThat(calls).hasSize(2);
        assertThat(calls.getFirst().tools()).containsExactlyInAnyOrder("read_file", "list_files", "glob_files",
                "grep_files", "write_file", "edit_file", "multi_edit", "execute", "todo_write", "diagnostics",
                "start_background", "read_background", "stop_background", "web_fetch", "skill", "task");
        var system = calls.getFirst().messages().getFirst();
        assertThat(system.getRole()).isEqualTo(MsgRole.SYSTEM);
        assertThat(system.getTextContent()).startsWith(Agents.basePrompt(root))
                .doesNotContain("## Workspace").doesNotContain("AgentStateStore").doesNotContain("memory_");
    }

    @Example
    void aRunLeavesNothingOfTheHarnessInTheProjectOrTheSettingsFolder() throws IOException {
        var calls = new CopyOnWriteArrayList<Call>();
        var before = files(root);
        try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
            var events = new ArrayList<AgentEvent>();
            agents.run("s1", "Read it", Session.Mode.AUTO, events::add);
            agents.run("s1", "Again", Session.Mode.AUTO, events::add);
            assertThat(events).filteredOn(e -> e instanceof AgentEvent.Finished)
                    .containsExactly(new AgentEvent.Finished("", false), new AgentEvent.Finished("", false));
        }
        assertThat(files(root)).isEqualTo(before);
        assertThat(files(userFolder)).isEmpty();
    }

    @Example
    void aSecondRunOfTheSameObjectCarriesTheConversation() {
        var calls = new CopyOnWriteArrayList<Call>();
        try (var agents = new Agents(root, reading(calls), AgentOptions.DEFAULT, userFolder)) {
            agents.run("s1", "Read it", Session.Mode.AUTO, e -> { });
            agents.run("s1", "Again", Session.Mode.AUTO, e -> { });
        }
        var third = calls.get(2).messages();
        assertThat(third.stream().map(Msg::getRole).toList()).containsExactly(MsgRole.SYSTEM, MsgRole.USER,
                MsgRole.ASSISTANT, MsgRole.TOOL, MsgRole.ASSISTANT, MsgRole.USER);
    }
}
