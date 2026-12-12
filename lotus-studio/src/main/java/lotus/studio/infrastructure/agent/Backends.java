package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lotus.agent.AgentEvent;
import lotus.agent.Context;
import lotus.agent.Crew;
import lotus.agent.CrewServer;
import lotus.agent.Hooks;
import lotus.agent.Lifecycle;
import lotus.agent.McpServers;
import lotus.agent.Outgoing;
import lotus.agent.Permissions;
import lotus.agent.References;
import lotus.agent.Replay;
import lotus.agent.Session;
import lotus.agent.claude.ClaudeCode;
import lotus.agent.codex.Codex;
import lotus.agent.codex.CodexServer;
import lotus.agent.opencode.OpenCode;
import lotus.agent.opencode.SignIn;
import lotus.agent.scope.AgentOptions;
import lotus.agent.scope.AgentSettings;
import lotus.agent.scope.Catalog;
import lotus.agent.setup.Effective;
import lotus.agent.setup.SetupStore;
import lotus.agent.setup.Target;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.infrastructure.lsp.SearchPath;

/**
 * The agent port over every provider the AI page offers: Anthropic and OpenAI-compatible services
 * through AgentScope ({@link SettingsAgent}), and Claude Code, Codex and OpenCode through their own
 * programs, found on the search path when first used and looked for again while missing. The
 * provider is read off the settings at each run; a session's later calls (answers, steers, stops)
 * go to the provider its turn ran on, whatever the settings say by then.
 *
 * <p>Engine (OOP shell): thread-safe; each runner made once and kept until this port closes.
 */
public final class Backends implements AgentPort, AutoCloseable {

  /** How long OpenCode's sign-in waits for the browser, and how often it asks meanwhile. */
  private static final Duration SIGN_IN = Duration.ofMinutes(10), POLL = Duration.ofSeconds(2);

  private final SettingsAgent engine;
  private final KeyFile keys;
  private final Supplier<Model> model;
  private final Supplier<AgentOptions> options;
  private volatile List<Path> path;
  private volatile ClaudeCode claude;
  private volatile Codex codex;
  private volatile OpenCode openCode;
  private volatile SetupStore setup;
  private final Path home;
  private final ProjectTrust trust;
  private final Map<Path, Codex> homes = new ConcurrentHashMap<>();
  private final Map<Path, CodexServer> servers = new ConcurrentHashMap<>();
  private final Map<String, CodexServer> serverOf = new ConcurrentHashMap<>();
  private final Map<String, Codex> codexOf = new ConcurrentHashMap<>();
  private final Map<String, AgentSettings.Provider> ranOn = new ConcurrentHashMap<>();
  private final Set<String> told = ConcurrentHashMap.newKeySet();
  private volatile Crew crew = Crew.NONE;
  private final Object crewLock = new Object();
  private CrewServer crewServer; // under crewLock

  /**
   * @param keys the API keys kept
   * @param model what the settings name now
   * @param options how the agent works now, as the Agent page of the settings says
   * @param path the folders searched for the providers' programs
   * @param home Lotus Studio's folder: the setup store, the trust record, {@code hooks.json}
   * @param transcripts the file a session is kept in, by the name the engine keeps it under
   */
  public Backends(
      KeyFile keys,
      Supplier<Model> model,
      Supplier<AgentOptions> options,
      List<Path> path,
      Path home,
      Function<String, Optional<Path>> transcripts) {
    this.home = home;
    this.trust = new ProjectTrust(home);
    this.engine =
        new SettingsAgent(
            keys,
            model,
            options,
            this::mcpServers,
            SearchPath::loginEnvironment,
            this::hooks,
            transcripts);
    this.keys = keys;
    this.model = model;
    this.options = options;
    this.path = List.copyOf(path);
  }

  @Override
  public boolean ready() {
    var p = model.get().provider();
    return switch (p) {
      case CLAUDE_CODE -> claude().isPresent();
      case CODEX -> codex().isPresent();
      case OPENCODE -> openCode().isPresent();
      case ANTHROPIC, OPENAI -> engine.ready();
    };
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
    var id = session.id();
    ranOn.put(id, m.provider());
    var out = new Outgoing(request, told(session, request), session.backend());
    switch (m.provider()) {
      case CLAUDE_CODE ->
          claude()
              .ifPresentOrElse(
                  c -> {
                    tell(root, Target.CLAUDE_CODE, trust.claude(root).isEmpty(), emit);
                    c.run(root, id, out, mode, m.model(), m.effort().claude, allowed(), emit);
                  },
                  () -> missing(m.provider(), emit));
      case CODEX -> runCodex(root, id, out, mode, m, emit);
      case OPENCODE ->
          openCode()
              .ifPresentOrElse(
                  o -> o.run(root, id, out.text(), mode, m.model(), emit),
                  () -> missing(m.provider(), emit));
      case ANTHROPIC, OPENAI -> engine.run(root, session, request, mode, Optional.of(m), emit);
    }
  }

  /**
   * Gives every provider {@code crew}'s tools (ADR 0076): Studio's own agent as tools, Claude Code
   * and Codex through the crew's MCP server on loopback, started at the first run that wants it and
   * stopped when this port closes. Call it once, before the first run.
   */
  public void crew(Crew crew) {
    this.crew = Objects.requireNonNull(crew, "crew");
    engine.crew(crew);
  }

  /** Where session {@code session} reaches the crew over MCP, the server started if it was not. */
  private Optional<String> crewAt(String session) {
    if (crew == Crew.NONE) {
      return Optional.empty();
    }
    synchronized (crewLock) {
      try {
        if (crewServer == null) {
          crewServer = CrewServer.start(crew);
        }
        return Optional.of(crewServer.url(session));
      } catch (IOException e) {
        return Optional.empty();
      }
    }
  }

  private void runCodex(
      Path root, String id, Outgoing out, Session.Mode mode, Model m, Consumer<AgentEvent> emit) {
    var found = codex();
    if (found.isEmpty()) {
      missing(m.provider(), emit);
      return;
    }
    boolean trusted = trust.codex(root).isEmpty();
    Path at;
    try {
      at = setup().codexHome(root, trusted);
    } catch (IOException | RuntimeException e) {
      emit.accept(
          new AgentEvent.Finished(
              "Could not set Codex up with what it may use: " + e.getMessage(), false));
      return;
    }
    tell(root, Target.CODEX, trusted, emit);
    var c =
        homes.computeIfAbsent(
            at, h -> found.get().at(h, () -> setup().codexEnvironment(root, trusted)));
    var server =
        servers.computeIfAbsent(
            at,
            h -> {
              var made = new CodexServer(c);
              made.crew(this::crewAt);
              return made;
            });
    serverOf.put(id, server);
    codexOf.put(id, c);
    try {
      if (server.runIfAvailable(
          root, id, out, mode, m.model(), m.effort().claude, allowed(), emit)) {
        return;
      }
      serverOf.remove(id);
      c.run(root, id, out, mode, m.model(), m.effort().claude, emit);
    } finally {
      setup().heal(at);
    }
  }

  /**
   * Says once per folder and provider which of the user's MCP servers a run there does not start (a
   * secret missing, a clashing variable).
   */
  private void tell(Path root, Target target, boolean trusted, Consumer<AgentEvent> emit) {
    List<String> lines;
    try {
      lines = setup().missing(root, trusted, target);
    } catch (RuntimeException e) {
      return;
    }
    var fresh =
        lines.stream()
            .filter(l -> told.add(root.toAbsolutePath() + ":" + target + ":" + l))
            .toList();
    if (!fresh.isEmpty()) {
      emit.accept(new AgentEvent.Note(notStarted(fresh)));
    }
  }

  /** What a run says of the MCP servers it does not start. */
  static String notStarted(List<String> lines) {
    return "Some MCP servers were not started: "
        + String.join("; ", lines)
        + ". Add a missing secret, or rename a clashing variable, in Settings › Skills & MCP.";
  }

  /**
   * The MCP servers the agent run by AgentScope may use in {@code root}: the user's, the project's
   * while its files are trusted, and the plugins', as the switches leave them on for Studio; and
   * what could not be read of them.
   */
  private McpServers.Read mcpServers(Path root) {
    try {
      var store = setup();
      var snapshot = store.read(root, trust.claude(root).isEmpty());
      var plan = store.resolved(snapshot.effective(Target.LOTUS), root);
      var problems = new ArrayList<>(snapshot.problems());
      if (!plan.missing().isEmpty()) {
        problems.add(
            notStarted(plan.missing().stream().map(References.Outcome.Missing::line).toList()));
      }
      return new McpServers.Read(plan.ready(), problems);
    } catch (RuntimeException e) {
      return new McpServers.Read(List.of(), List.of("MCP servers: " + e.getMessage()));
    }
  }

  /**
   * The hooks the agent run by AgentScope runs in {@code root}: the commands after an edit in
   * Studio's {@code hooks.json}, and the lifecycle hooks the setup leaves on for Studio, the
   * project's own ({@code .claude/settings.json}, {@code .lotuspad/hooks.json}) only while its
   * files are trusted.
   */
  SettingsAgent.Hooked hooks(Path root) {
    var problems = new ArrayList<String>();
    var afterEdit = new ArrayList<Hooks.Hook>();
    var file = home.resolve(Hooks.FILE);
    try {
      if (Files.isRegularFile(file)) {
        var read = Hooks.parse(Files.readString(file));
        afterEdit.addAll(read.afterEdit());
        read.problems().forEach(p -> problems.add(Hooks.FILE + ": " + p));
      }
    } catch (IOException | RuntimeException e) {
      problems.add(Hooks.FILE + ": " + e.getMessage());
    }
    var lifecycle = new ArrayList<Lifecycle.Command>();
    try {
      var snapshot = setup().read(root, trust.claude(root).isEmpty());
      for (var e : snapshot.effective(Target.LOTUS)) {
        if (e.payload() instanceof Effective.Payload.Hook(var c)) {
          lifecycle.add(c);
        }
      }
    } catch (RuntimeException e) {
      problems.add("Hooks: " + e.getMessage());
    }
    return new SettingsAgent.Hooked(afterEdit, lifecycle, problems);
  }

  @Override
  public boolean background(String session) {
    var p = ranOn.get(session);
    return (p == AgentSettings.Provider.ANTHROPIC || p == AgentSettings.Provider.OPENAI)
        && engine.background(session);
  }

  @Override
  public List<Trust.Question> untrusted(Path root) {
    return switch (model.get().provider()) {
      case CLAUDE_CODE, ANTHROPIC, OPENAI -> trust.claude(root);
      case CODEX -> trust.codex(root);
      case OPENCODE -> List.of();
    };
  }

  /**
   * The setup store in Studio's folder, made on first use: picking its secret store reads the
   * platform.
   */
  private SetupStore setup() {
    var made = setup;
    if (made == null) {
      synchronized (this) {
        made = setup;
        if (made == null) {
          made = SetupStore.of(home);
          setup = made;
        }
      }
    }
    return made;
  }

  @Override
  public void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    answer(root, session, allowed, Map.of(), mode, emit);
  }

  @Override
  public void answer(
      Path root,
      String session,
      Map<String, Boolean> allowed,
      Map<String, String> inputs,
      Session.Mode mode,
      Consumer<AgentEvent> emit) {
    switch (ranOn(session)) {
      case CLAUDE_CODE -> on(claude(), c -> c.answer(session, allowed, inputs, emit), emit);
      case CODEX ->
          on(
              Optional.ofNullable(serverOf.get(session)),
              s -> s.answer(session, allowed, emit),
              emit);
      case OPENCODE -> on(openCode(), o -> o.answer(session, allowed, emit), emit);
      case ANTHROPIC, OPENAI -> engine.answer(root, session, allowed, mode, emit);
    }
  }

  @Override
  public boolean steer(Path root, String session, String id, String text) {
    return switch (ranOn(session)) {
      case CLAUDE_CODE -> existing(claude).map(c -> c.steer(session, id, text)).orElse(false);
      case CODEX ->
          Optional.ofNullable(serverOf.get(session))
              .map(s -> s.steer(session, id, text))
              .orElse(false);
      case OPENCODE -> false;
      case ANTHROPIC, OPENAI -> engine.steer(root, session, id, text);
    };
  }

  @Override
  public void stop(String session) {
    switch (ranOn(session)) {
      case CLAUDE_CODE -> existing(claude).ifPresent(c -> c.stop(session));
      case CODEX -> {
        Optional.ofNullable(serverOf.get(session)).ifPresent(s -> s.stop(session));
        Optional.ofNullable(codexOf.get(session)).ifPresent(c -> c.stop(session));
      }
      case OPENCODE -> existing(openCode).ifPresent(o -> o.stop(session));
      case ANTHROPIC, OPENAI -> engine.stop(session);
    }
  }

  @Override
  public void forget(Path root, String session) {
    engine.forget(root, session);
    existing(claude).ifPresent(c -> c.forget(session));
    Optional.ofNullable(serverOf.remove(session)).ifPresent(s -> s.forget(session));
    Optional.ofNullable(codexOf.remove(session)).ifPresent(c -> c.forget(session));
    existing(openCode).ifPresent(o -> o.forget(session));
    ranOn.remove(session);
  }

  @Override
  public Context context(Path root, String session) {
    return switch (ranOn(session)) {
      case CLAUDE_CODE -> claude().map(c -> c.context(root, session)).orElse(Context.EMPTY);
      case CODEX -> Codex.context(root);
      case OPENCODE -> Context.EMPTY;
      case ANTHROPIC, OPENAI -> engine.context(root, session);
    };
  }

  @Override
  public Access access(AgentSettings.Provider provider) {
    return switch (provider) {
      case CLAUDE_CODE -> program(provider, claude(), ClaudeCode::account, ClaudeCode::models);
      case CODEX -> program(provider, codex(), Codex::account, Codex::models);
      case OPENCODE -> program(provider, openCode(), OpenCode::account, OpenCode::models);
      case ANTHROPIC, OPENAI -> keyed(provider);
    };
  }

  @Override
  public Access saveKey(AgentSettings.Provider provider, String key) throws IOException {
    keys.keep(provider, key);
    return access(provider);
  }

  @Override
  public Access forgetKey(AgentSettings.Provider provider) throws IOException {
    keys.keep(provider, "");
    return access(provider);
  }

  @Override
  public SignIn.Attempt openCodeSignIn() throws IOException {
    return installedOpenCode().signIn();
  }

  @Override
  public SignIn.Status openCodeSignedIn(SignIn.Attempt attempt) throws IOException {
    var o = installedOpenCode();
    var until = System.nanoTime() + SIGN_IN.toNanos();
    var status = SignIn.Status.PENDING;
    try {
      while (!status.ended() && System.nanoTime() < until) {
        Thread.sleep(POLL.toMillis());
        status = o.status(attempt);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      o.cancel(attempt);
      throw new IOException("The sign-in was stopped", e);
    }
    if (!status.ended()) {
      o.cancel(attempt);
      return SignIn.Status.EXPIRED;
    }
    return status;
  }

  private OpenCode installedOpenCode() throws IOException {
    return openCode()
        .orElseThrow(() ->
            new IOException("OpenCode is not installed. Install it with: " + OpenCode.INSTALL));
  }

  @Override
  public void close() {
    engine.close();
    existing(claude).ifPresent(ClaudeCode::close);
    servers.values().forEach(CodexServer::close);
    homes.values().forEach(Codex::close);
    existing(codex).ifPresent(Codex::close);
    existing(openCode).ifPresent(OpenCode::close);
    synchronized (crewLock) {
      if (crewServer != null) {
        crewServer.close();
        crewServer = null;
      }
    }
  }

  /**
   * A program's state: not installed, or installed, signed in as it says, and the models it lists
   * (none when it could not list them).
   */
  private static <T> Access program(
      AgentSettings.Provider provider,
      Optional<T> found,
      Asking<T, String> account,
      Asking<T, List<Catalog.Entry>> models) {
    if (found.isEmpty()) {
      return new Access(provider, false, "", "");
    }
    String said;
    try {
      said = account.ask(found.get());
    } catch (IOException | RuntimeException e) {
      said = "Could not ask: " + e.getMessage();
    }
    return new Access(provider, true, said, "", ids(() -> models.ask(found.get())));
  }

  /** The ids of the models {@code listed} gives, each once; none when it fails. */
  private static List<String> ids(Callable<List<Catalog.Entry>> listed) {
    try {
      return listed.call().stream()
          .map(Catalog.Entry::id)
          .filter(id -> !id.isBlank())
          .distinct()
          .toList();
    } catch (Exception e) {
      return List.of();
    }
  }

  /** A service's state: where its key comes from, and the key masked. */
  private Access keyed(AgentSettings.Provider provider) {
    var key = keys.key(provider);
    String account;
    if (keys.fromEnvironment(provider)) {
      account = "Key from " + KeyFile.variable(provider).orElse("the environment");
    } else if (!key.isEmpty()) {
      account = "Key kept in Lotus Studio's folder";
    } else if (provider == AgentSettings.Provider.OPENAI
        && SettingsAgent.local(model.get())
        && model.get().provider() == provider) {
      account = "A service on this machine takes no key";
    } else {
      account = "No key yet";
    }
    var m = model.get();
    var sent =
        key.isEmpty() && m.provider() == provider && SettingsAgent.local(m)
            ? SettingsAgent.LOCAL
            : key;
    var models =
        sent.isEmpty()
            ? List.<String>of()
            : ids(() ->
                Catalog.fetch(
                    new AgentSettings(
                        provider,
                        sent,
                        m.model(),
                        m.provider() == provider ? m.baseUrl() : "",
                        m.effort(),
                        AgentSettings.Auth.KEY,
                        Map.of()),
                    () -> ""));
    return new Access(provider, true, account, Access.masked(key), models);
  }

  /** What one of a provider's programs is asked: its account, its models; may block or fail. */
  @FunctionalInterface
  private interface Asking<T, R> {
    R ask(T program) throws IOException;
  }

  /**
   * The conversation as a program that does not know the session is told it: everything said so
   * far, ending with {@code request}; nothing when nothing was said yet.
   */
  private static String told(Session session, String request) {
    return session.items().isEmpty() ? "" : Replay.message(session, request);
  }

  private Predicate<Permissions.Call> allowed() {
    return call -> Permissions.allowed(options.get().allowedCommands(), call);
  }

  private AgentSettings.Provider ranOn(String session) {
    return ranOn.getOrDefault(session, model.get().provider());
  }

  private static void missing(AgentSettings.Provider p, Consumer<AgentEvent> emit) {
    emit.accept(new AgentEvent.Finished("Install it first: " + Access.install(p), false));
  }

  private static <T> void on(Optional<T> runner, Consumer<T> act, Consumer<AgentEvent> emit) {
    runner.ifPresentOrElse(act, () -> emit.accept(new AgentEvent.Finished("", false)));
  }

  private static <T> Optional<T> existing(T runner) {
    return Optional.ofNullable(runner);
  }

  private synchronized Optional<ClaudeCode> claude() {
    if (claude == null) {
      claude =
          found(ClaudeCode::find)
              .map(p -> {
                var c = new ClaudeCode(p, path);
                c.answerQuestions(true);
                c.trustProjects(dir -> trust.claude(dir).isEmpty());
                c.setup(setup().claudeSetup());
                c.crew(this::crewAt);
                return c;
              })
              .orElse(null);
    }
    return Optional.ofNullable(claude);
  }

  private synchronized Optional<Codex> codex() {
    if (codex == null) {
      codex =
          found(Codex::find)
              .map(p -> {
                var c = new Codex(p, path);
                c.trustProjects(dir -> trust.codex(dir).isEmpty());
                c.crew(this::crewAt);
                return c;
              })
              .orElse(null);
    }
    return Optional.ofNullable(codex);
  }

  private synchronized Optional<OpenCode> openCode() {
    if (openCode == null) {
      openCode = found(OpenCode::find).map(p -> new OpenCode(p, path)).orElse(null);
    }
    return Optional.ofNullable(openCode);
  }

  /** A program on the search path, looked for again in what a new terminal would search. */
  private Optional<Path> found(Function<List<Path>, Optional<Path>> find) {
    var at = find.apply(path);
    if (at.isPresent()) {
      return at;
    }
    path = SearchPath.refreshed(path);
    return find.apply(path);
  }
}
