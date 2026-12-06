package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import net.jqwik.api.Example;

/**
 * A command left running: started under a name, read while it runs, stopped; and one {@code execute} runs that the
 * user moves to the background, which answers at once and goes on running under a name.
 */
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

    @Example
    void closingKillsACommandLeftRunningAndItsChildren() throws Exception {
        var root = Files.createTempDirectory("background");
        var tools = new BackgroundTools(root, new lotus.process.PipeProcesses());
        tools.start("sleep 30 & echo started; wait", "sleeper");
        var pids = ProcessHandle.current().descendants().filter(h -> h.info().command().orElse("").endsWith("sleep")).toList();
        assertThat(pids).isNotEmpty();
        tools.close();
        tools.close();
        for (var h : pids) {
            h.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(h.isAlive()).isFalse();
        }
    }

    @Example
    void aRunningCommandMovedToTheBackgroundAnswersAndGoesOn() throws Exception {
        var root = Files.createTempDirectory("background");
        var ctx = io.agentscope.core.agent.RuntimeContext.builder().userId("u").sessionId("s1").build();
        try (var background = new BackgroundTools(root, new lotus.process.PipeProcesses())) {
            var tools = new ProjectTools(root, background);
            assertThat(tools.detach("s1")).as("nothing runs yet").isFalse();
            var answer = new java.util.concurrent.CompletableFuture<String>();
            Thread.ofVirtual().start(() -> {
                try {
                    answer.complete(tools.execute(ctx, "echo started; sleep 30", 60));
                } catch (Exception e) {
                    answer.completeExceptionally(e);
                }
            });
            long until = System.currentTimeMillis() + 5000;
            while (!tools.detach("s1") && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            var text = answer.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(text).startsWith("The user moved it to the background as command-1");
            until = System.currentTimeMillis() + 5000;
            while (!background.read("command-1").contains("started") && System.currentTimeMillis() < until) {
                Thread.sleep(20);
            }
            assertThat(background.read("command-1")).contains("is running").contains("started");
            assertThat(background.stop("command-1")).contains("ended");
            assertThat(tools.detach("s1")).as("its call answered").isFalse();
        } finally {
            try (var walk = Files.walk(root)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }
}
