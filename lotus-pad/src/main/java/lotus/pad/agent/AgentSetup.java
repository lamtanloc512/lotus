package lotus.pad.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.scope.SkillFiles;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.SetupStore;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Target;

/**
 * What the agent may use besides Lotuspad's own tools, as the right-hand panel's Customize section
 * lists it: the plugins installed and the marketplaces added, the MCP servers with how each
 * connected, and the skills, commands and subagents, each with whose it is (the user's, the
 * project's or a plugin's) and its file. A value; {@link #read} reads the disk, so call it from a
 * command.
 *
 * @param plugins the plugins installed, in id order
 * @param markets the marketplaces added, each with its list
 * @param servers the MCP servers: the user's, then the plugins'
 * @param skills the skills
 * @param commands the custom commands
 * @param agents the subagents defined in files
 * @param problems what could not be read
 * @param snapshot where each item came from and how it is switched for each target (ADR 0082)
 */
public record AgentSetup(
    List<Plugin> plugins,
    List<PluginStore.Shelf> markets,
    List<Server> servers,
    List<Part> skills,
    List<Part> commands,
    List<Part> agents,
    List<String> problems,
    Snapshot snapshot) {

  /** Nothing read yet. */
  public static final AgentSetup EMPTY =
      new AgentSetup(
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          List.of(),
          Snapshot.EMPTY);

  AgentSetup(
      List<Plugin> plugins,
      List<PluginStore.Shelf> markets,
      List<Server> servers,
      List<Part> skills,
      List<Part> commands,
      List<Part> agents,
      List<String> problems) {
    this(plugins, markets, servers, skills, commands, agents, problems, Snapshot.EMPTY);
  }

  public AgentSetup {
    plugins = List.copyOf(plugins);
    markets = List.copyOf(markets);
    servers = List.copyOf(servers);
    skills = List.copyOf(skills);
    commands = List.copyOf(commands);
    agents = List.copyOf(agents);
    problems = List.copyOf(problems);
    Objects.requireNonNull(snapshot, "snapshot");
  }

  /** The item's entry in the snapshot, if it has one. */
  Optional<Effective.Entry> entry(Item item) {
    return snapshot.entry(item);
  }

  /** Whether {@code target} gets {@code item} here; an item the snapshot does not name is on. */
  public boolean on(Item item, Target target) {
    return entry(item).map(e -> snapshot.on(e, target)).orElse(true);
  }

  /**
   * Where {@code item} came from, as the snapshot says; Lotuspad's own when it does not name it.
   */
  lotus.agent.setup.Origin source(Item item) {
    return entry(item).map(Effective.Entry::origin).orElse(lotus.agent.setup.Origin.LOTUS);
  }

  /** This with only what {@code target} gets: the plugins, servers and parts it is handed. */
  public AgentSetup gets(Target target) {
    if (snapshot.inventory().isEmpty()) {
      return this;
    }
    return new AgentSetup(
        plugins.stream().filter(p -> on(Item.plugin(p.id()), target)).toList(),
        markets,
        servers.stream().filter(s -> on(Item.mcp(s.name()), target)).toList(),
        skills.stream().filter(s -> on(Item.skill(s.name()), target)).toList(),
        target == Target.CODEX
            ? List.of()
            : commands.stream().filter(s -> on(Item.command(s.name()), target)).toList(),
        agents.stream().filter(s -> on(Item.agent(s.name()), target)).toList(),
        problems,
        snapshot);
  }

  /** Whose a part is. */
  public enum Whose {
    /** The user's, in {@code ~/.lotuspad}. */
    USER,
    /** The project's, in its {@code .lotuspad} or {@code .claude} folder. */
    PROJECT,
    /** This project's for this user alone ({@link McpScope#LOCAL}). */
    LOCAL,
    /** A plugin's. */
    PLUGIN
  }

  /**
   * Whose a part is.
   *
   * @param whose the user's, the project's or a plugin's
   * @param plugin the plugin's name, or {@code ""}
   */
  public record Origin(Whose whose, String plugin) {

    static final Origin USER = new Origin(Whose.USER, "");
    static final Origin PROJECT = new Origin(Whose.PROJECT, "");

    public Origin {
      Objects.requireNonNull(whose, "whose");
      Objects.requireNonNull(plugin, "plugin");
    }

    /** As the panel shows it: You, Project, or the plugin's name. */
    public String label() {
      return switch (whose) {
        case USER -> "You";
        case PROJECT -> "Project";
        case LOCAL -> "Local";
        case PLUGIN -> plugin;
      };
    }
  }

  /**
   * A skill, command or subagent.
   *
   * @param name its name, as the agent and the user call it
   * @param description what it is for
   * @param origin whose it is
   * @param file its file
   */
  public record Part(String name, String description, Origin origin, Path file) {
    public Part {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(description, "description");
      Objects.requireNonNull(origin, "origin");
      Objects.requireNonNull(file, "file");
    }
  }

  /** How an MCP server connected. */
  public enum State {
    /** It answered, with tools. */
    CONNECTED,
    /** It could not be started or did not answer. */
    FAILED,
    /** It starts with the agent's first request in this folder. */
    WAITING
  }

  /**
   * An MCP server.
   *
   * @param name its name; a plugin's is {@code plugin:<plugin>:<name>}
   * @param kind how it is reached
   * @param origin the user's ({@code mcp.json}) or a plugin's
   * @param state how it connected
   * @param tools its tools, when connected
   * @param why why it failed, or {@code ""}
   */
  public record Server(
      String name,
      McpServers.Kind kind,
      Origin origin,
      State state,
      List<String> tools,
      String why) {
    public Server {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(kind, "kind");
      Objects.requireNonNull(origin, "origin");
      Objects.requireNonNull(state, "state");
      tools = List.copyOf(tools);
      Objects.requireNonNull(why, "why");
    }

    /** Its name without the plugin's prefix. */
    public String shortName() {
      return origin.whose() == Whose.PLUGIN
          ? name.substring(("plugin:" + origin.plugin() + ":").length())
          : name;
    }
  }

  /**
   * An installed plugin.
   *
   * @param id {@code name@marketplace}, or its name
   * @param name its name
   * @param market its marketplace, or {@code ""}
   * @param version its version, or {@code ""}
   * @param description one line about it
   * @param enabled whether the agent uses it
   * @param root its folder
   * @param unused the parts it gives that Lotuspad does not use
   */
  public record Plugin(
      String id,
      String name,
      String market,
      String version,
      String description,
      boolean enabled,
      Path root,
      List<String> unused) {
    public Plugin {
      Objects.requireNonNull(id, "id");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(market, "market");
      Objects.requireNonNull(version, "version");
      Objects.requireNonNull(description, "description");
      Objects.requireNonNull(root, "root");
      unused = List.copyOf(unused);
    }
  }

  /** Whether there is nothing to list. */
  public boolean isEmpty() {
    return plugins.isEmpty()
        && markets.isEmpty()
        && servers.isEmpty()
        && skills.isEmpty()
        && commands.isEmpty()
        && agents.isEmpty();
  }

  /**
   * What the section's header counts: {@code 3 skills · 2 MCP · 1 plugin}; empty when there is
   * nothing.
   */
  public String count() {
    var out = new ArrayList<String>();
    if (!plugins.isEmpty()) {
      out.add(plugins.size() == 1 ? "1 plugin" : plugins.size() + " plugins");
    }
    if (!servers.isEmpty()) {
      out.add(servers.size() + " MCP");
    }
    if (!skills.isEmpty()) {
      out.add(skills.size() == 1 ? "1 skill" : skills.size() + " skills");
    }
    if (!commands.isEmpty()) {
      out.add(commands.size() == 1 ? "1 command" : commands.size() + " commands");
    }
    return String.join(" · ", out);
  }

  /**
   * The parts a plugin gives, of those listed: {@code 2 skills, 1 MCP server}; {@code ""} for none.
   */
  public String gives(String plugin) {
    var out = new ArrayList<String>();
    long s = skills.stream().filter(p -> p.origin().plugin().equals(plugin)).count();
    long c = commands.stream().filter(p -> p.origin().plugin().equals(plugin)).count();
    long a = agents.stream().filter(p -> p.origin().plugin().equals(plugin)).count();
    long m = servers.stream().filter(p -> p.origin().plugin().equals(plugin)).count();
    if (s > 0) {
      out.add(s == 1 ? "1 skill" : s + " skills");
    }
    if (c > 0) {
      out.add(c == 1 ? "1 command" : c + " commands");
    }
    if (a > 0) {
      out.add(a == 1 ? "1 subagent" : a + " subagents");
    }
    if (m > 0) {
      out.add(m == 1 ? "1 MCP server" : m + " MCP servers");
    }
    return String.join(", ", out);
  }

  /**
   * How the agent's MCP servers connected in a folder, as far as it knows.
   *
   * @param started whether the agent for the folder was made, so its servers were started
   * @param connected the servers that answered, each with its tools
   * @param failed those that did not, each with why
   */
  public record Connections(
      boolean started, Map<String, List<String>> connected, Map<String, String> failed) {

    /** No agent made yet. */
    public static final Connections NONE = new Connections(false, Map.of(), Map.of());

    public Connections {
      connected = Map.copyOf(connected);
      failed = Map.copyOf(failed);
    }
  }

  /**
   * Reads what the agent in {@code root} may use: the user's settings in {@code settingsFolder},
   * the plugins of {@code store}, and the servers' {@code connections}. Never throws: what cannot
   * be read is named.
   */
  public static AgentSetup read(
      Path settingsFolder, Path root, PluginStore store, Connections connections) {
    return read(settingsFolder, root, store, connections, Optional.empty(), false);
  }

  /**
   * {@link #read(Path, Path, PluginStore, Connections)} with what {@code setup} keeps for every
   * provider (ADR 0082): every plugin's parts, on or off, the project's servers while it is {@code
   * trusted}, and the snapshot of switches.
   */
  public static AgentSetup read(
      Path settingsFolder,
      Path root,
      PluginStore store,
      Connections connections,
      Optional<SetupStore> setup,
      boolean trusted) {
    var problems = new ArrayList<String>();
    var listed = store.installed();
    problems.addAll(listed.problems());
    var plugins =
        listed.plugins().stream()
            .map(p ->
                new Plugin(
                    p.entry().id(),
                    p.entry().name(),
                    p.entry().market(),
                    p.entry().version(),
                    p.manifest().description(),
                    p.entry().enabled(),
                    p.root(),
                    p.manifest().unused()))
            .toList();
    var settings = settingsFolder.toAbsolutePath().normalize();
    var files =
        setup.isPresent()
            ? new SkillFiles(settings, root, listed::plugins)
            : new SkillFiles(settings, root, listed::enabled);
    var skills =
        files.skillsFound().stream()
            .map(f ->
                new Part(f.value().name(), f.value().description(), origin(f, settings), f.file()))
            .toList();
    var commands =
        files.commandsFound().stream()
            .map(f ->
                new Part(f.value().name(), f.value().description(), origin(f, settings), f.file()))
            .toList();
    var agents =
        files.agentsFound().stream()
            .map(f ->
                new Part(f.value().name(), f.value().description(), origin(f, settings), f.file()))
            .toList();
    var servers = new ArrayList<Server>();
    var file = settings.resolve("mcp.json");
    try {
      var own =
          Files.isRegularFile(file)
              ? McpServers.parse(Files.readString(file))
              : new McpServers.Read(List.of(), List.of());
      own.problems().forEach(x -> problems.add("mcp.json: " + x));
      own.servers().forEach(s -> servers.add(server(s, Origin.USER, connections)));
    } catch (IOException e) {
      problems.add("mcp.json: " + e.getMessage());
    }
    if (trusted && setup.isPresent()) {
      for (var f :
          List.of(root.resolve(".mcp.json"), root.resolve(".lotuspad").resolve("mcp.json"))) {
        try {
          if (Files.isRegularFile(f)) {
            var theirs = McpServers.parseEither(Files.readString(f));
            theirs
                .servers()
                .forEach(s -> {
                  servers.removeIf(x -> x.name().equals(s.name()));
                  servers.add(server(s, Origin.PROJECT, connections));
                });
          }
        } catch (IOException e) {
          problems.add(f.getFileName() + ": " + e.getMessage());
        }
      }
    }
    if (setup.isPresent()) {
      var local = McpScope.LOCAL.file(settings, root);
      try {
        if (Files.isRegularFile(local)) {
          McpServers.parseEither(Files.readString(local))
              .servers()
              .forEach(s -> {
                servers.removeIf(x -> x.name().equals(s.name()));
                servers.add(server(s, new Origin(Whose.LOCAL, ""), connections));
              });
        }
      } catch (IOException e) {
        problems.add("local mcp.json: " + e.getMessage());
      }
    }
    var theirs = PluginStore.servers(setup.isPresent() ? listed.plugins() : listed.enabled());
    problems.addAll(theirs.problems());
    for (var s : theirs.servers()) {
      var plugin =
          s.name().substring("plugin:".length(), s.name().indexOf(':', "plugin:".length()));
      servers.add(server(s, new Origin(Whose.PLUGIN, plugin), connections));
    }
    var snapshot = setup.map(x -> x.read(root, trusted)).orElse(Snapshot.EMPTY);
    return new AgentSetup(
        plugins, store.markets(), servers, skills, commands, agents, problems, snapshot);
  }

  private static Origin origin(SkillFiles.Found<?> f, Path settings) {
    return f.plugin()
        .map(p -> new Origin(Whose.PLUGIN, p))
        .orElse(
            f.file().toAbsolutePath().normalize().startsWith(settings)
                ? Origin.USER
                : Origin.PROJECT);
  }

  private static Server server(McpServers.Server s, Origin origin, Connections c) {
    var tools = c.connected().get(s.name());
    if (tools != null) {
      return new Server(s.name(), s.kind(), origin, State.CONNECTED, tools, "");
    }
    var why = c.failed().get(s.name());
    if (why != null || c.started()) {
      return new Server(
          s.name(),
          s.kind(),
          origin,
          State.FAILED,
          List.of(),
          Optional.ofNullable(why).orElse("not connected; it is started again with the agent"));
    }
    return new Server(s.name(), s.kind(), origin, State.WAITING, List.of(), "");
  }
}
