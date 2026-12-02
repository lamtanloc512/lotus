package lotus.pad;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;

/**
 * The agent port on AgentScope: one {@link Agents} for the open folder, made again when the folder or the
 * key changes. Engine (OOP): thread-safe; closes the agent it replaces.
 */
final class ScopeAgents implements AgentPort {

    private AgentSettings settings = AgentSettings.load();
    private lotus.agent.scope.AgentOptions options;
    private Agents agents;

    ScopeAgents(lotus.agent.scope.AgentOptions options) {
        this.options = options;
    }

    private synchronized Agents on(Path root) {
        var dir = root.toAbsolutePath().normalize();
        if (agents == null || !agents.root().equals(dir)) {
            if (agents != null) {
                agents.close();
            }
            agents = Agents.of(dir, settings, options);
        }
        return agents;
    }

    @Override
    public void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
        on(root).run(session, request, mode, emit);
    }

    @Override
    public void answer(Path root, String session, Map<String, Boolean> allowed, Session.Mode mode,
                       Consumer<AgentEvent> emit) {
        on(root).answer(session, allowed, mode, emit);
    }

    @Override
    public synchronized void stop(String session) {
        if (agents != null) {
            agents.stop(session);
        }
    }

    @Override
    public synchronized boolean ready() {
        return settings.ready();
    }

    @Override
    public synchronized String model() {
        return settings.model();
    }

    @Override
    public synchronized AgentSettings settings() {
        return settings;
    }

    @Override
    public synchronized void configure(AgentSettings next, lotus.agent.scope.AgentOptions nextOptions)
            throws IOException {
        if (!next.equals(settings)) {
            next.save();
        }
        settings = next;
        options = nextOptions;
        if (agents != null) {
            agents.close();
            agents = null; // the next run builds the agent with these
        }
    }

    @Override
    public synchronized String saveKey(String key) throws IOException {
        settings = settings.withKey(key);
        settings.save();
        if (agents != null) {
            agents.close();
            agents = null; // the next run builds the agent with the new key
        }
        return settings.model();
    }
}
