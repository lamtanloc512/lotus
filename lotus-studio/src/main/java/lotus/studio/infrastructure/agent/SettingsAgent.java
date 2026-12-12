package lotus.studio.infrastructure.agent;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Crew;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Agents;
import lotus.agent.scope.Caching;
import lotus.studio.domain.agent.Model;

/**
 * The agent port on AgentScope: one {@link Agents} per folder, model and options, made when that
 * folder is first run in on them and kept until this port closes, so a session's conversation and
 * its MCP servers live as long as the window does. The model is read again at each run, so a change
 * in the settings takes effect on the next request.
 *
 * <p>A session's conversation is remembered under a key of this folder and the session's id, which
 * is the same in every launch, so a session read back from the last launch carries on where it was;
 * one the engine does not remember any more is told the conversation as text ({@link Replay}).
 *
 * <p>Engine (OOP shell): thread-safe; one run per session at a time, as the engine has it.
 */
public final class SettingsAgent implements AgentPort, AutoCloseable {

  private final KeyFile keys;
  private final Supplier<Model> model;
  private final Supplier<AgentOptions> options;
  private final Function<Path, McpServers.Read> mcp;
  private final Supplier<Map<String, String>> environment;
  private final Function<Path, Hooked> hooks;
  private final Function<String, Optional<Path>> transcripts;
  private final Map<Key, List<String>> problems = new HashMap<>();
  private final Map<Key, Agents> agents = new HashMap<>();
  private final Map<String, Agents> ranOn = new ConcurrentHashMap<>();
  private volatile Crew crew = Crew.NONE;

  /** A folder, the model run in it, the key it sends and how it works: one agent each. */
  private record Key(Path root, Model model, String secret, AgentOptions options) {

    /** Never the key itself. */
    @Override
    public String toString() {
      return "Key[root=" + root + ", model=" + model + "]";
    }
  }

  /**
   * What an agent made for a folder runs on its own events: the commands after it edits a file they
   * match, the lifecycle hooks before and after each tool call, on each request, at a session's
   * start and when it would stop, and what could not be read of them. Value type.
   *
   * @param afterEdit the commands run after an edit, from {@code hooks.json}'s {@code afterEdit}
   * @param lifecycle the lifecycle hooks the setup leaves on for Studio's own agent
   * @param problems what could not be read, each said once with the folder's other problems
   */
  public record Hooked(
      List<Hooks.Hook> afterEdit, List<Lifecycle.Command> lifecycle, List<String> problems) {

    public Hooked {
      afterEdit = List.copyOf(afterEdit);
      lifecycle = List.copyOf(lifecycle);
      problems = List.copyOf(problems);
    }

    /** No hooks. */
    public static final Hooked NONE = new Hooked(List.of(), List.of(), List.of());
  }

  /**
   * @param keys the API keys kept
   * @param model what the settings name now
   * @param options how the agent works now, as the Agent page of the settings says
   */
  public SettingsAgent(KeyFile keys, Supplier<Model> model, Supplier<AgentOptions> options) {
    this(
        keys,
        model,
        options,
        root -> new McpServers.Read(List.of(), List.of()),
        Map::of,
        root -> Hooked.NONE,
        name -> Optional.empty());
  }

  /**
   * As above, each agent connected to the MCP servers {@code mcp} reads for its folder, which run
   * with {@code environment}, and running the hooks {@code hooks} reads for its folder, told where
   * a session is kept by {@code transcripts}, which maps the name the engine keeps it under to its
   * file.
   */
  public SettingsAgent(
      KeyFile keys,
      Supplier<Model> model,
      Supplier<AgentOptions> options,
      Function<Path, McpServers.Read> mcp,
      Supplier<Map<String, String>> environment,
      Function<Path, Hooked> hooks,
      Function<String, Optional<Path>> transcripts) {
    this.keys = keys;
    this.model = model;
    this.options = options;
    this.mcp = mcp;
    this.environment = environment;
    this.hooks = hooks;
    this.transcripts = transcripts;
  }

  @Override
  public boolean ready() {
    return ready(model.get());
  }

  private boolean ready(Model m) {
    return m.chosen() && engineRuns(m.provider()) && !usedKey(m).isEmpty();
  }

  @Override
  public void run(
      Path root, Session session, String request, Session.Mode mode, Consumer<AgentEvent> emit) {
    run(root, session, request, mode, Optional.empty(), emit);
  }

  @Override
  public void run(
      Path root,
      Session session,
      String request,
      Session.Mode mode,
      Optional<Model> on,
      Consumer<AgentEvent> emit) {
    var m = on.orElseGet(model);
    if (!ready(m)) {
      emit.accept(
          new AgentEvent.Finished(
              m.chosen()
                  ? "No key for "
                      + (m.provider() == AgentSettings.Provider.OPENAI ? "OpenAI" : "Anthropic")
                      + " yet: add one in Settings › AI."
                  : "Choose a model in Settings first.",
              false));
      return;
    }
    var a = agent(root, m);
    ranOn.put(session.id(), a);
    var said = said(root, m);
    if (!said.isEmpty()) {
      emit.accept(
          new AgentEvent.Note(
              "Some of your agent settings could not be used: " + String.join("; ", said)));
    }
    a.run(session.id(), key(root, session.id()), request, replay(session, request), mode, emit);
  }

  /**
   * Gives each agent made from now on {@code crew}'s tools ({@link Agents#crew}), so its sessions
   * start sessions run by the user's bots (ADR 0076).
   */
  public void crew(Crew crew) {
    this.crew = Objects.requireNonNull(crew, "crew");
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
    var asked = ranOn.get(session);
    (asked != null ? asked : agent(root)).answer(session, allowed, mode, emit);
  }

  /**
   * Moves the command session {@code session} runs to the background, on the agent its turn runs
   * on; {@code false} when none runs.
   */
  @Override
  public boolean background(String session) {
    var a = ranOn.get(session);
    return a != null && a.background(session);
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
  public Context context(Path root, String session) {
    var m = model.get();
    var on = Optional.ofNullable(ranOn.get(session)).orElseGet(() -> agent(root));
    return on.carried(
        Caching.of(
                new AgentSettings(
                    m.provider(),
                    "",
                    m.model(),
                    m.baseUrl(),
                    m.effort(),
                    AgentSettings.Auth.KEY,
                    Map.of()))
            .why());
  }

  @Override
  public void close() {
    for (var a : agents.values()) {
      a.close();
    }
    agents.clear();
    ranOn.clear();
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
   * that pauses to ask is answered by the agent that asked, whatever the settings say by then (the
   * agent each session last ran on is remembered).
   */
  private Agents agent(Path root) {
    return agent(root, model.get());
  }

  /** As above, on {@code m}. */
  private synchronized Agents agent(Path root, Model m) {
    return agents.computeIfAbsent(
        key(root, m),
        k -> {
          var made =
              Agents.of(
                  k.root(),
                  new AgentSettings(
                      m.provider(),
                      k.secret(),
                      m.model(),
                      m.baseUrl(),
                      m.effort(),
                      AgentSettings.Auth.KEY,
                      Map.of()),
                  k.options());
          var env = environment.get();
          made.environment(env);
          var hooked = hooks.apply(k.root());
          made.hooks(hooked.afterEdit());
          made.lifecycle(hooked.lifecycle());
          made.transcripts(transcripts);
          if (crew != Crew.NONE) {
            made.crew(crew);
          }
          var read = mcp.apply(k.root());
          var all = new ArrayList<>(hooked.problems());
          all.addAll(read.problems());
          all.addAll(made.connect(read.servers(), env));
          problems.put(k, all);
          return made;
        });
  }

  private Key key(Path root, Model m) {
    return new Key(root.toAbsolutePath().normalize(), m, usedKey(m), options.get());
  }

  /** What the agent on {@code root} could not use, said once: empty after the first ask. */
  private synchronized List<String> said(Path root, Model m) {
    var out = problems.remove(key(root, m));
    return out == null ? List.of() : out;
  }

  /** Whether AgentScope runs {@code provider}: its own models, not a command line's. */
  static boolean engineRuns(AgentSettings.Provider provider) {
    return provider == AgentSettings.Provider.ANTHROPIC
        || provider == AgentSettings.Provider.OPENAI;
  }

  /**
   * The key a run on {@code m} sends: the one kept, else, for an OpenAI-compatible service on this
   * machine (a local Ollama, say), a stand-in, since such a service takes none.
   */
  private String usedKey(Model m) {
    var kept = keys.key(m.provider());
    return kept.isEmpty() && local(m) ? LOCAL : kept;
  }

  /** What a service on this machine is sent for a key. */
  static final String LOCAL = "local";

  /** Whether {@code m} is an OpenAI-compatible service on this machine. */
  static boolean local(Model m) {
    if (m.provider() != AgentSettings.Provider.OPENAI || m.baseUrl().isBlank()) {
      return false;
    }
    try {
      var host = URI.create(m.baseUrl().strip()).getHost();
      return host != null
          && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
    } catch (IllegalArgumentException e) {
      return false;
    }
  }
}
