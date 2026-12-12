package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Questions;
import lotus.agent.Session;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.AgentSettings;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.lsp.Trust;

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
   * As above, on {@code on} when it names a model, as a session a bot runs does (ADR 0076), else on
   * the model the settings name. A port with one model runs every request on it.
   */
  default void run(
      Path root,
      Session session,
      String request,
      Session.Mode mode,
      Optional<Model> on,
      Consumer<AgentEvent> emit) {
    run(root, session, request, mode, emit);
  }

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

  /**
   * Moves the command session {@code session}'s run is running to the background, where it goes on
   * and the agent reads or stops it; the call answers at once with the output so far. {@code false}
   * when no command runs or the provider has no background. Any thread.
   */
  default boolean background(String session) {
    return false;
  }

  /**
   * The model's answer to {@code prompt}, asked once in {@code root} in a session of its own that
   * is forgotten after, its tools refused: how a conversation is summed up when it is compacted.
   * Runs on the provider the settings name. Blocks; call it from a {@code Cmd}.
   *
   * @throws IOException if the model wrote nothing, with what the run said when it failed
   */
  default String summarize(Path root, String prompt) throws IOException {
    var id = "summary-" + UUID.randomUUID();
    var text = new StringBuilder();
    var error = new StringBuilder();
    try {
      run(
          root,
          Session.start(id, Session.Mode.PLAN),
          prompt,
          Session.Mode.PLAN,
          e -> {
            switch (e) {
              case AgentEvent.Text(var block, var delta) -> text.append(delta);
              case AgentEvent.Finished(var why, var stopped) when !why.isEmpty() ->
                  error.append(why);
              case AgentEvent.Approval a -> stop(id);
              default -> {}
            }
          });
    } finally {
      forget(root, id);
    }
    var summary = text.toString().strip();
    if (summary.isEmpty()) {
      throw new IOException(error.isEmpty() ? "The model wrote nothing" : error.toString());
    }
    return summary;
  }

  /** Stops session {@code session}'s run, after which {@link #run} reports it ended. */
  void stop(String session);

  /**
   * Forgets what the engine remembers of session {@code session} on {@code root}: its file is gone,
   * so an id given again starts a conversation of its own.
   */
  default void forget(Path root, String session) {}

  /**
   * What a request of session {@code session} in {@code root} carries before its conversation, as
   * the backend it runs on loads it: the system prompt, instruction files, skills, subagents, tools
   * and MCP servers, and the conversation too where the backend counts it. Blocks while a
   * provider's program is asked; call it from a {@code Cmd}.
   */
  default Context context(Path root, String session) throws IOException {
    return Context.EMPTY;
  }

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

  /**
   * Begins signing in to the OpenCode account through OpenCode's own server, and answers the page
   * to finish it in. The account's keys stay with OpenCode.
   *
   * @throws IOException if OpenCode is not here or gave no page
   */
  default SignIn.Attempt openCodeSignIn() throws IOException {
    throw new IOException("OpenCode is not set up here");
  }

  /**
   * Waits until {@code attempt} ends in the browser, at most ten minutes, then cancels it, and
   * answers how it ended. Blocks; call it from a {@code Cmd}.
   *
   * @throws IOException if OpenCode cannot be asked, or the wait was stopped
   */
  default SignIn.Status openCodeSignedIn(SignIn.Attempt attempt) throws IOException {
    throw new IOException("OpenCode is not set up here");
  }

  /**
   * What to ask the user before a run in {@code root} loads the folder's own agent files (hooks,
   * MCP servers, tools allowed without asking): the files that run something and are not trusted as
   * they are now. Until they are, a run loads only the user's own settings. Reads the disk.
   */
  default List<Trust.Question> untrusted(Path root) {
    return List.of();
  }
}
