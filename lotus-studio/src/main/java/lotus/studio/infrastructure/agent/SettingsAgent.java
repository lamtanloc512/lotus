package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lotus.agent.AgentEvent;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.studio.domain.agent.Model;

/**
 * The agent port on AgentScope: one {@link Agents} per folder and model, made when that folder is
 * first run in on that model and kept until this port closes, so a session's conversation and its
 * MCP servers live as long as the window does. The model is read again at each run, so a change in
 * the settings takes effect on the next request.
 *
 * <p>A session's conversation is remembered under a key of this folder and the session's id, which
 * is the same in every launch, so a session read back from the last launch carries on where it was;
 * one the engine does not remember any more is told the conversation as text ({@link Replay}).
 *
 * <p>Engine (OOP shell): thread-safe; one run per session at a time, as the engine has it.
 */
public final class SettingsAgent implements AgentPort, AutoCloseable {

  private final Path home;
  private final Supplier<Model> model;
  private final Map<Key, Agents> agents = new HashMap<>();

  /** A folder and the model run in it: one agent each. */
  private record Key(Path root, Model model) {}

  /**
   * @param home Lotus Studio's folder, where the key file lives
   * @param model what the settings name now
   */
  public SettingsAgent(Path home, Supplier<Model> model) {
    this.home = home;
    this.model = model;
  }

  @Override
  public boolean ready() {
    var m = model.get();
    return m.chosen() && engineRuns(m.provider()) && !key(m.provider()).isEmpty();
  }

  @Override
  public void run(
      Path root, Session session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
    var m = model.get();
    if (!ready()) {
      emit.accept(
          new AgentEvent.Finished(
              m.chosen()
                  ? "No key for " + m.provider().name().toLowerCase(Locale.ROOT) + " yet."
                  : "Choose a model in Settings first.",
              false));
      return;
    }
    agent(root)
        .run(session.id(), key(root, session.id()), request, replay(session, request), mode, emit);
  }

  @Override
  public void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    if (!ready()) {
      emit.accept(new AgentEvent.Finished("Choose a model in Settings first.", false));
      return;
    }
    agent(root).answer(session, allowed, mode, emit);
  }

  /**
   * Hands the steer to the agent on {@code root} whose turn in {@code session} runs: its inbox,
   * drained before the model's next reasoning step. The model may have changed in the settings
   * since the turn started, so each agent kept for the folder is asked; only the one running takes
   * it.
   */
  @Override
  public boolean steer(Path root, String session, String id, String text) {
    var folder = root.toAbsolutePath().normalize();
    List<Agents> onRoot;
    synchronized (this) {
      onRoot =
          agents.entrySet().stream()
              .filter(e -> e.getKey().root().equals(folder))
              .map(Map.Entry::getValue)
              .toList();
    }
    for (var a : onRoot) {
      if (a.steer(session, id, text)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public void stop(String session) {
    for (var a : agents.values()) {
      a.stop(session);
    }
  }

  @Override
  public void forget(Path root, String session) {
    Agents.discard(Agents.settingsFolder(), key(root, session));
  }

  @Override
  public void close() {
    for (var a : agents.values()) {
      a.close();
    }
    agents.clear();
  }

  /**
   * What the engine keeps a session's conversation under: the folder it works in and its id, which
   * are the same in every launch, so a session read back is carried on rather than begun again.
   */
  static String key(Path root, String session) {
    return root.toAbsolutePath().normalize() + "/" + session;
  }

  /**
   * What the engine has to be told when it does not remember {@code session} any more: the
   * conversation so far, ending with {@code request}; nothing when the session has not said
   * anything yet, or when a backend that keeps it between launches knows it already.
   */
  static Optional<String> replay(Session session, String request) {
    return session.backend().known() || session.items().isEmpty()
        ? Optional.empty()
        : Optional.of(Replay.message(session, request));
  }

  /**
   * The agent on {@code root} answering with the model the settings name now, made on first use and
   * kept. A model the settings no longer name keeps its agent here until this port closes: a run
   * that pauses to ask is answered by the agent that asked, whatever the settings say by then.
   */
  private synchronized Agents agent(Path root) {
    var m = model.get();
    return agents.computeIfAbsent(
        new Key(root.toAbsolutePath().normalize(), m),
        k ->
            Agents.of(
                k.root(),
                new AgentSettings(
                    m.provider(),
                    key(m.provider()),
                    m.model(),
                    m.baseUrl(),
                    m.effort(),
                    AgentSettings.Auth.KEY,
                    Map.of())));
  }

  /** Whether AgentScope runs {@code provider}: its own models, not a command line's. */
  private static boolean engineRuns(AgentSettings.Provider provider) {
    return provider == AgentSettings.Provider.ANTHROPIC
        || provider == AgentSettings.Provider.OPENAI;
  }

  /**
   * The key of {@code provider}: {@code ANTHROPIC_API_KEY} or {@code OPENAI_API_KEY} in the
   * environment, else the one kept in {@code agent.properties} beside the settings, readable by the
   * user only; {@code ""} when it has none.
   */
  private String key(AgentSettings.Provider provider) {
    var name =
        switch (provider) {
          case ANTHROPIC -> "ANTHROPIC_API_KEY";
          case OPENAI -> "OPENAI_API_KEY";
          default -> "";
        };
    if (name.isEmpty()) {
      return "";
    }
    var fromEnvironment = System.getenv(name);
    if (fromEnvironment != null && !fromEnvironment.isBlank()) {
      return fromEnvironment.strip();
    }
    var file = home.resolve("agent.properties");
    if (!Files.isReadable(file)) {
      return "";
    }
    var props = new Properties();
    try (Reader in = Files.newBufferedReader(file)) {
      props.load(in);
    } catch (IOException e) {
      return "";
    }
    var wanted = provider.name().toLowerCase(Locale.ROOT) + ".api_key";
    var kept = props.getProperty(wanted, "");
    return kept.strip();
  }
}
