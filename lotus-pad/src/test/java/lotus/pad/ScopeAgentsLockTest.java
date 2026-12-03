package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lotus.agent.scope.AgentOptions;
import net.jqwik.api.Example;

/**
 * What the UI thread asks the agent port (its settings, its model, whether it is ready, whether Codex and Claude
 * Code are installed) never waits for the port's lock, which a run holds while it builds an agent and connects its
 * MCP servers (npx can take many seconds).
 */
class ScopeAgentsLockTest {

    @Example
    void whatAMenuAsksAnswersWhileAnotherThreadHoldsTheLock() throws Exception {
        var home = System.getProperty("user.home");
        System.setProperty("user.home", Files.createTempDirectory("scope-lock").toString());
        try {
            var inside = new CountDownLatch(1);
            var release = new CountDownLatch(1);
            var agents = new ScopeAgents(AgentOptions.DEFAULT, Optional.empty(), Optional::empty, Optional::empty);
            var holder = Thread.ofVirtual().start(() -> {
                synchronized (agents) { // what a run does while it builds an agent and connects its MCP servers
                    inside.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            assertThat(inside.await(10, TimeUnit.SECONDS)).isTrue();

            var asked = new CountDownLatch(1);
            Thread.ofVirtual().start(() -> {
                agents.settings();
                agents.model();
                agents.ready();
                agents.canUseCodex();
                agents.canUseClaudeCode();
                asked.countDown();
            });
            boolean answered = asked.await(5, TimeUnit.SECONDS);
            release.countDown();
            holder.join(10_000);
            assertThat(answered).as("what a menu asks was answered while the lock was held").isTrue();
        } finally {
            System.setProperty("user.home", home);
        }
    }
}
