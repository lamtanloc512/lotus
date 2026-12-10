package lotus.studio.infrastructure.agent;

import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Questions;
import lotus.agent.Session;

/**
 * The coding agent as the window sees it: whether a model is ready, one request run, a run stopped,
 * and a closed session forgotten. The real one runs AgentScope ({@link SettingsAgent}); a test
 * gives its own. Methods that run the agent block until the turn ends or pauses, so they are called
 * from a {@code Cmd}, off the UI thread, and report through {@code emit}.
 */
public interface AgentPort {

  /** Whether a request can run at all: a model is named and its key is here. */
  boolean ready();

  /**
   * Runs {@code request} in session {@code session} on {@code root}, reporting as it goes. The
   * session is the conversation as it was before the request: an engine that does not remember it
   * (a session read back from the last launch) is told what was said rather than starting blank.
   */
  void run(
      Path root, Session session, String request, Session.Mode mode, Consumer<AgentEvent> emit);

  /**
   * Answers the calls a paused run waits for: {@code allowed} names each call and whether it may
   * run. The rest of the turn is reported as a run is.
   */
  void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Session.Mode mode,
      Consumer<AgentEvent> emit);

  /**
   * As above, an allowed call with an input in {@code inputs} running with that input: the user's
   * answers to the agent's questions ({@link Questions#answered}). An engine that cannot change a
   * call's input answers without them.
   */
  default void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Map<String, String> inputs,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    answer(root, session, allowed, mode, emit);
  }

  /** Stops session {@code session}'s run, after which {@link #run} reports it ended. */
  void stop(String session);

  /**
   * Forgets what the engine remembers of session {@code session} on {@code root}: its file is gone,
   * so an id given again starts a conversation of its own.
   */
  default void forget(Path root, String session) {}
}
