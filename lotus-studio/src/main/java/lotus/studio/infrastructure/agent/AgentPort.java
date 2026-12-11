package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.ai.Access;

/**
 * The coding agent as the window sees it: whether a model is ready, one request run, a request
 * steered into a running turn, a run stopped, and a closed session forgotten. The real one runs
 * AgentScope ({@link SettingsAgent}); a test gives its own. Methods that run the agent block until
 * the turn ends or pauses, so they are called from a {@code Cmd}, off the UI thread, and report
 * through {@code emit}.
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

  /**
   * Sends {@code text} into session {@code session}'s running turn on {@code root} as steer {@code
   * id}: the model reads it at its next step, and the run being reported says so with {@link
   * AgentEvent.Steered} before it ends. {@code false} when the backend will not take it into this
   * turn (none is running, the backend cannot steer): the caller sends it as a request of its own
   * instead. A steer taken is never kept for a later turn, so one the turn ends without reading is
   * the caller's again. Asked about one steer at a time per session, in the order they were sent.
   * Blocks briefly; call it from a {@code Cmd}.
   */
  default boolean steer(Path root, String session, String id, String text) {
    return false;
  }

  /** Stops session {@code session}'s run, after which {@link #run} reports it ended. */
  void stop(String session);

  /**
   * Forgets what the engine remembers of session {@code session} on {@code root}: its file is gone,
   * so an id given again starts a conversation of its own.
   */
  default void forget(Path root, String session) {}

  /**
   * How {@code provider} stands on this machine: whether it can run here, the account it is signed
   * in with, the key kept for it (masked). Blocks while a provider's program is asked; call it from
   * a {@code Cmd}.
   */
  default Access access(AgentSettings.Provider provider) {
    return new Access(provider, true, "", "");
  }

  /**
   * Keeps {@code key} as {@code provider}'s, readable by the user only, and answers how it stands
   * then.
   *
   * @throws IOException if the key cannot be kept, or the provider takes no key
   */
  default Access saveKey(AgentSettings.Provider provider, String key) throws IOException {
    throw new IOException("This agent keeps no keys");
  }

  /**
   * Forgets the key kept for {@code provider}, and answers how it stands then.
   *
   * @throws IOException if the file of keys cannot be written
   */
  default Access forgetKey(AgentSettings.Provider provider) throws IOException {
    throw new IOException("This agent keeps no keys");
  }
}
