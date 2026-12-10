package lotus.studio.infrastructure.agent;

import java.nio.file.Path;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;

/**
 * The coding agent as the window sees it: whether a model is ready, one request run, and a run
 * stopped. The real one runs AgentScope ({@link SettingsAgent}); a test gives its own. Methods that
 * run the agent block until the turn ends or pauses, so they are called from a {@code Cmd}, off the
 * UI thread, and report through {@code emit}.
 */
public interface AgentPort {

  /** Whether a request can run at all: a model is named and its key is here. */
  boolean ready();

  /** Runs {@code request} in session {@code session} on {@code root}, reporting as it goes. */
  void run(Path root, String session, String request, Session.Mode mode, Consumer<AgentEvent> emit);

  /** Stops session {@code session}'s run, after which {@link #run} reports it ended. */
  void stop(String session);
}
