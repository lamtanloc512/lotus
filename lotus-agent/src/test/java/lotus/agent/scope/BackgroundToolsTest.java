package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import net.jqwik.api.Example;

/** A command left running: started under a name, read while it runs, stopped. */
class BackgroundToolsTest {

    @Example
    void startReadStop() throws Exception {
        var root = Files.createTempDirectory("background");
        try (var tools = new BackgroundTools(root, new lotus.process.PipeProcesses())) {
            var started = tools.start("echo listening on 8080; sleep 30", "server");
            assertThat(started).startsWith("server is running").contains("listening on 8080");
            assertThat(tools.start("sleep 1", "server")).startsWith("Error: server is running already");
            assertThat(tools.read("server")).contains("running");
            assertThat(tools.read("other")).contains("there are: server");
            assertThat(tools.stop("server")).startsWith("server is stopped");
            assertThat(tools.read("server")).contains("stopped");
            assertThat(tools.start("echo done", "server")).contains("done"); // the name is free again
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
