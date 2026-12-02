package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.tool.Toolkit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.agent.AgentEvent;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** {@code multi_edit} on a temporary folder: failure writes nothing, success reports one change. */
class MultiEditToolTest {

    private Path root;
    private ProjectTools tools;
    private final List<AgentEvent> events = new ArrayList<>();
    private final RuntimeContext ctx = RuntimeContext.builder().userId("lotus").sessionId("s1").build();

    @BeforeTry
    void folder() throws IOException {
        root = Files.createTempDirectory("lotus-multi-edit");
        Files.writeString(root.resolve("Greeting.java"), "class Greeting {\n    String text = \"old\";\n    int n = 1;\n}\n");
        tools = new ProjectTools(root);
        tools.listen("s1", events::add);
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private String read() throws IOException {
        return Files.readString(root.resolve("Greeting.java"));
    }

    @Example
    void failureWritesNothing() throws IOException {
        var before = read();
        var result = tools.multiEdit(ctx, "Greeting.java", List.of(
                new ProjectTools.Edit("old", "new", false),
                new ProjectTools.Edit("missing", "x", false)));
        assertThat(result).startsWith("Error: edit 2 of 2 failed in Greeting.java: old_string not found");
        assertThat(read()).isEqualTo(before);
        assertThat(events).isEmpty();
    }

    @Example
    void twoOccurrencesNeedReplaceAll() throws IOException {
        var before = read();
        var result = tools.multiEdit(ctx, "Greeting.java", List.of(
                new ProjectTools.Edit("int n", "int m", false),
                new ProjectTools.Edit("\"", "'", false)));
        assertThat(result).startsWith("Error: edit 2 of 2 failed").contains("occurs 2 times");
        assertThat(read()).isEqualTo(before);
    }

    @Example
    void successWritesOnceAndReportsOneChange() throws IOException {
        var before = read();
        var result = tools.multiEdit(ctx, "Greeting.java", List.of(
                new ProjectTools.Edit("old", "new", false),
                new ProjectTools.Edit("new", "fresh", false),
                new ProjectTools.Edit("int n = 1", "int n = 2", false)));
        assertThat(result).isEqualTo("Edited Greeting.java (3 edit(s), 3 replacement(s))");
        var after = read();
        assertThat(after).isEqualTo(before.replace("old", "fresh").replace("int n = 1", "int n = 2"));
        assertThat(events).containsExactly(new AgentEvent.FileChanged("Greeting.java", before, after));
    }

    @Example
    void emptyListIsAnError() throws IOException {
        var before = read();
        assertThat(tools.multiEdit(ctx, "Greeting.java", List.of())).startsWith("Error: no edits given");
        assertThat(read()).isEqualTo(before);
        assertThat(events).isEmpty();
    }

    @Example
    void schemaIsAnArrayOfObjects() {
        var toolkit = new Toolkit();
        toolkit.registerTool(tools);
        var schema = toolkit.getToolSchemas().stream().filter(s -> s.getName().equals("multi_edit")).findFirst()
                .orElseThrow();
        @SuppressWarnings("unchecked")
        var props = (java.util.Map<String, Object>) schema.getParameters().get("properties");
        @SuppressWarnings("unchecked")
        var edits = (java.util.Map<String, Object>) props.get("edits");
        assertThat(edits.get("type")).isEqualTo("array");
        @SuppressWarnings("unchecked")
        var items = (java.util.Map<String, Object>) edits.get("items");
        assertThat(items.get("type")).isEqualTo("object");
        @SuppressWarnings("unchecked")
        var itemProps = (java.util.Map<String, Object>) items.get("properties");
        assertThat(itemProps).containsKeys("old_string", "new_string", "replace_all");
    }
}
