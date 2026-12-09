package lotus.pad;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lotus.agent.McpServers;
import lotus.agent.PluginStore;
import lotus.agent.Plugins;
import lotus.agent.References;
import lotus.agent.scope.AgentSettings;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.Importer;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Target;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.AgentPort;
import lotus.pad.agent.AgentSetup;

/**
 * The right-hand panel's Customize section: what the agent may use besides Lotuspad's own tools
 * ({@link AgentSetup}), read off the UI thread for the folder the shown session works in. Plugins
 * turn on and off with a switch, and a press on a skill, command or subagent opens its file.
 */
final class Customize {

  private Customize() {}

  /** What the section is told. */
  sealed interface Msg extends Pad.Msg {}

  /** The section's groups of rows, top to bottom; each folds to its title. */
  enum Group {
    PLUGINS("Plugins"),
    MARKETS("Marketplaces"),
    SERVERS("MCP servers"),
    SKILLS("Skills"),
    COMMANDS("Commands"),
    AGENTS("Subagents");

    final String title;

    Group(String title) {
      this.title = title;
    }

    /** The key of the group's box. */
    String key() {
      return name().toLowerCase(Locale.ROOT);
    }

    /** The key of the row {@code id} of this group, as the pointer's row is named. */
    String row(String id) {
      return key() + ":" + id;
    }
  }

  /** A group with more rows than this shows folded until the user opens it. */
  static final int FOLD_ABOVE = 8;

  /**
   * How the section shows, view state the user sets: the groups turned from how they show by
   * default ({@link #open}), and the row the pointer is on (its trash button shows only then).
   * Value type: immutable. Laws: turning a group twice gives the state back; the pointer entering a
   * row and leaving it gives no row.
   *
   * @param turned the groups the user turned from their default
   * @param hot the row the pointer is on, named by {@link Group#row}, if any
   */
  record Shown(Set<Group> turned, Optional<String> hot) {

    static final Shown EMPTY = new Shown(Set.of(), Optional.empty());

    Shown {
      turned = Set.copyOf(turned);
      Objects.requireNonNull(hot, "hot");
    }

    /** Group {@code g} turned from its default, or back. */
    Shown turn(Group g) {
      var set = new HashSet<>(turned);
      if (!set.remove(g)) {
        set.add(g);
      }
      return new Shown(set, hot);
    }

    /**
     * The pointer came onto row {@code row}, or left it: leaving a row the pointer has since come
     * onto another of changes nothing.
     */
    Shown hot(String row, boolean over) {
      if (over) {
        return hot.filter(row::equals).isPresent() ? this : new Shown(turned, Optional.of(row));
      }
      return hot.filter(row::equals).isPresent() ? new Shown(turned, Optional.empty()) : this;
    }
  }

  /**
   * Whether group {@code g} of {@code rows} rows shows its rows: open unless long, as the user
   * turned it.
   */
  static boolean open(Shown shown, Group g, int rows) {
    return (rows <= FOLD_ABOVE) != shown.turned().contains(g);
  }

  /** Fold group {@code group} to its title, or open it. */
  record Fold(Group group) implements Msg {}

  /** The pointer came onto the row {@code row} ({@code over}) or left it. */
  record Hot(String row, boolean over) implements Msg {}

  /** Read again what the agent may use in the shown session's folder. */
  record Read() implements Msg {}

  /** What the agent may use in {@code root} was read. */
  record Was(Path root, AgentSetup setup) implements Msg {}

  /** Turn the plugin {@code id} on or off. */
  record Turn(String id, boolean on) implements Msg {}

  /** Copy in again what Claude Code and Codex have that was not imported yet (ADR 0082). */
  record ImportAgain() implements Msg {}

  /**
   * An import from Claude Code and Codex ended: the source keys it copied in, what failed, and what
   * {@code root} reads as after it.
   */
  record Imported(List<String> copied, List<String> problems, Path root, AgentSetup setup)
      implements Msg {
    Imported {
      copied = List.copyOf(copied);
      problems = List.copyOf(problems);
    }
  }

  /**
   * Copies in, off the UI thread, what Claude Code and Codex have that Lotuspad has not imported
   * yet, then reads the shown session's folder again.
   */
  static Cmd<Pad.Msg> importAll(Pad.Model m, Pad.Env env) {
    var root = root(m);
    var agent = env.agent();
    return Cmd.perform(
        () -> {
          var r = agent.importSetup();
          return new Imported(r.copied(), r.problems(), root, agent.setup(root));
        },
        r -> r.fold(x -> x, e -> new Failed("Could not import from Claude Code and Codex", e)));
  }

  /** What an import says in a toast: {@code 12 skills, 3 MCP servers}. */
  static String imported(List<String> copied) {
    var counts = Importer.counts(copied);
    var out = new ArrayList<String>();
    counts.forEach((kind, n) ->
        out.add(
            n
                + " "
                + switch (kind) {
                  case MCP -> n == 1 ? "MCP server" : "MCP servers";
                  case PLUGIN -> n == 1 ? "plugin" : "plugins";
                  case SKILL -> n == 1 ? "skill" : "skills";
                  case COMMAND -> n == 1 ? "command" : "commands";
                  case AGENT -> n == 1 ? "subagent" : "subagents";
                  case HOOK -> n == 1 ? "hook" : "hooks";
                }));
    return String.join(", ", out);
  }

  /** A change could not be made. */
  record Failed(String what, String why) implements Msg {}

  /** Open the file of a skill, command or subagent. */
  record OpenPart(Path file) implements Msg {}

  /** What the section's + menu adds. */
  enum Adding {
    /** An MCP server in {@code ~/.lotuspad/mcp.json}. */
    MCP("MCP Server", Icons.SERVER),
    /** A skill. */
    SKILL("Skill", Icons.SPARKLES),
    /** A custom command. */
    COMMAND("Command", Icons.HASH),
    /** A subagent. */
    AGENT("Subagent", Icons.BOT),
    /** A marketplace, or a plugin from a folder. */
    PLUGIN("Plugins", Icons.PACKAGE);

    final String label;
    final Icon icon;

    Adding(String label, Icon icon) {
      this.label = label;
      this.icon = icon;
    }

    Optional<NewParts.Kind> part() {
      return switch (this) {
        case SKILL -> Optional.of(NewParts.Kind.SKILL);
        case COMMAND -> Optional.of(NewParts.Kind.COMMAND);
        case AGENT -> Optional.of(NewParts.Kind.AGENT);
        case MCP, PLUGIN -> Optional.empty();
      };
    }
  }

  /**
   * The add dialog: what it adds, its fields as typed, and where it stands.
   *
   * @param adding what it adds
   * @param name the name of the server or part
   * @param detail the server's command line or address, the part's description, or where plugins
   *     come from
   * @param project whether a part is the project's ({@code .claude}) rather than the user's
   * @param market the marketplace whose plugins it lists, once one was added, or {@code ""}
   * @param busy whether the disk or the network is being asked
   * @param error why the last try failed, or {@code ""}
   * @param wish what a skill, command or subagent should do, in the user's words, for the agent to
   *     draft it from, or {@code ""}
   */
  record Form(
      Adding adding,
      String name,
      String detail,
      boolean project,
      String market,
      boolean busy,
      String error,
      String wish)
      implements Harness.Dialog {

    Form {
      Objects.requireNonNull(adding, "adding");
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(detail, "detail");
      Objects.requireNonNull(market, "market");
      Objects.requireNonNull(error, "error");
      Objects.requireNonNull(wish, "wish");
    }

    Form(
        Adding adding,
        String name,
        String detail,
        boolean project,
        String market,
        boolean busy,
        String error) {
      this(adding, name, detail, project, market, busy, error, "");
    }

    static Form of(Adding adding) {
      return new Form(adding, "", "", false, "", false, "");
    }

    Form busy(boolean b) {
      return new Form(adding, name, detail, project, market, b, b ? "" : error, wish);
    }

    Form failed(String why) {
      return new Form(adding, name, detail, project, market, false, why, wish);
    }
  }

  /** Open the add dialog for {@code adding}. */
  record Add(Adding adding) implements Msg {}

  /** The dialog's name as typed. */
  record Name(String text) implements Msg {}

  /** The dialog's second field as typed. */
  record Detail(String text) implements Msg {}

  /** Make the part the project's, or the user's. */
  record Whose(boolean project) implements Msg {}

  /** Add what the dialog says. */
  record Submit() implements Msg {}

  /** What a new skill, command or subagent should do, as typed. */
  record Wish(String text) implements Msg {}

  /** Make the part the dialog says, then have a new session draft it from the dialog's wish. */
  record Draft() implements Msg {}

  /**
   * The part {@code made} made, for a new session titled {@code title} to draft with the first
   * request {@code prompt}.
   */
  record Drafted(Made made, String title, String prompt) implements Msg {}

  /** Install {@code plugin} of marketplace {@code market}. */
  record Install(String market, String plugin) implements Msg {}

  /**
   * What the dialog asked for was made in {@code root}: the setup read after it, a file to open,
   * and the marketplace to list (the dialog stays to install from it), or none (it closes).
   */
  record Made(Path root, AgentSetup setup, Optional<Path> open, Optional<String> market)
      implements Msg {}

  /** What the dialog asked for could not be made. */
  record Refused(String why) implements Msg {}

  /** A row of the section that a menu acts on. */
  sealed interface Row {

    /** An installed plugin. */
    record PluginRow(String id, String name, boolean enabled) implements Row {}

    /** A marketplace the user added. */
    record MarketRow(String name) implements Row {}

    /** An MCP server, and whose it is. */
    record ServerRow(String name, AgentSetup.Whose whose) implements Row {}

    /** A skill, command or subagent, its file and whose it is. */
    record PartRow(NewParts.Kind kind, String name, Path file, AgentSetup.Whose whose)
        implements Row {}
  }

  /**
   * The dialog that asks before something is removed.
   *
   * @param row what is removed
   * @param busy whether the disk is being changed
   * @param error why the last try failed, or {@code ""}
   */
  record Removing(Row row, boolean busy, String error) implements Harness.Dialog {

    Removing {
      Objects.requireNonNull(row, "row");
      Objects.requireNonNull(error, "error");
    }
  }

  /** List the plugins of the marketplace {@code market} to install. */
  record Browse(String market) implements Msg {}

  /** Fetch the marketplace {@code market} again. */
  record Update(String market) implements Msg {}

  /** The marketplace {@code market} was fetched again. */
  record Updated(String market, Path root, AgentSetup setup) implements Msg {}

  /** Ask before removing {@code row}. */
  record Ask(Row row) implements Msg {}

  /** Remove what the dialog names. */
  record Remove() implements Msg {}

  /** It was removed; the section reads as {@code setup}. */
  record Removed(String what, Path root, AgentSetup setup) implements Msg {}

  /**
   * Whether {@code row} may be removed from Lotuspad: a plugin's own servers and parts go with
   * their plugin.
   */
  static boolean removable(Row row) {
    return switch (row) {
      case Row.PluginRow p -> true;
      case Row.MarketRow mk -> true;
      case Row.ServerRow s -> s.whose() != AgentSetup.Whose.PLUGIN;
      case Row.PartRow p -> p.whose() != AgentSetup.Whose.PLUGIN;
    };
  }

  /**
   * What moving part {@code p} to the Trash takes: a skill's folder when its file is the {@code
   * SKILL.md} of a folder named after it, else the file itself.
   */
  static Path trashed(Row.PartRow p) {
    var parent = p.file().getParent();
    return p.kind() == NewParts.Kind.SKILL
            && p.file().getFileName().toString().equals("SKILL.md")
            && parent != null
            && parent.getFileName() != null
            && parent.getParent() != null
            && parent.getParent().getFileName() != null
            && parent.getParent().getFileName().toString().equals("skills")
        ? parent
        : p.file();
  }

  /** The folder the shown session works in. */
  static Path root(Pad.Model m) {
    var h = m.harness();
    return h.layout().root(h.session().id(), m.root());
  }

  /**
   * Reads what the agent may use in the shown session's folder, and how Claude Code last said its
   * MCP servers stand there ({@link McpSignIns}).
   */
  static Cmd<Pad.Msg> read(Pad.Model m, Pad.Env env) {
    var root = root(m);
    var agent = env.agent();
    return Cmd.batch(
        Cmd.perform(
            () -> agent.setup(root),
            r ->
                r.fold(
                    s -> new Was(root, s),
                    e -> new Failed("Could not read the agent's skills and plugins", e))),
        McpSignIns.look(root, env));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var h = m.harness();
    return switch (msg) {
      case Read() -> Next.of(m, read(m, env));
      case Was(var root, var setup) ->
          Next.of(m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup)))));
      case Turn(var id, var on) -> {
        var agent = env.agent();
        var store = agent.plugins();
        if (store.isEmpty()) {
          yield Toasts.show(m, Kit.Tone.ERROR, "Plugins are not kept here", id);
        }
        var root = root(m);
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  store.get().enable(id, on);
                  agent.reload();
                  return agent.setup(root);
                },
                r ->
                    r.fold(
                        s -> new Was(root, s),
                        e -> new Failed("Could not turn " + id + (on ? " on" : " off"), e))));
      }
      case Failed(var what, var why) -> Toasts.show(m, Kit.Tone.ERROR, what, why);
      case Fold(var group) -> Next.of(shown(m, h.layout().chat().customize().turn(group)));
      case Hot(var row, var over) -> {
        var was = h.layout().chat().customize();
        var now = was.hot(row, over);
        yield now == was ? Next.of(m) : Next.of(shown(m, now));
      }
      case ImportAgain() -> Next.of(m, importAll(m, env));
      case Imported(var copied, var problems, var root, var setup) -> {
        var stored = m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup))));
        if (!copied.isEmpty()) {
          yield Toasts.show(
              stored,
              Kit.Tone.SUCCESS,
              "Imported from Claude Code and Codex",
              imported(copied)
                  + (problems.isEmpty() ? "" : "; " + problems.size() + " could not be copied"));
        }
        yield Next.of(stored); // nothing new: a launch says nothing
      }
      case OpenPart(var file) -> Harness.update(m, new Harness.OpenInEditor(file.toString()), env);
      case Add(var adding) ->
          adding == Adding.MCP
              ? McpForm.open(m, env)
              : Next.of(m.harness(h.dialog(Optional.of(Form.of(adding)))));
      case Name(var text) ->
          form(m)
              .map(f ->
                  Next.<Pad.Model, Pad.Msg>of(
                      dialog(
                          m,
                          new Form(
                              f.adding(),
                              text,
                              f.detail(),
                              f.project(),
                              f.market(),
                              f.busy(),
                              f.error(),
                              f.wish()))))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Detail(var text) ->
          form(m)
              .map(f ->
                  Next.<Pad.Model, Pad.Msg>of(
                      dialog(
                          m,
                          new Form(
                              f.adding(),
                              f.name(),
                              text,
                              f.project(),
                              f.market(),
                              f.busy(),
                              f.error(),
                              f.wish()))))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Whose(var project) ->
          form(m)
              .map(f ->
                  Next.<Pad.Model, Pad.Msg>of(
                      dialog(
                          m,
                          new Form(
                              f.adding(),
                              f.name(),
                              f.detail(),
                              project,
                              f.market(),
                              f.busy(),
                              f.error(),
                              f.wish()))))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Submit() ->
          form(m)
              .filter(f -> !f.busy())
              .map(f -> submit(m, f, env, false))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Wish(var text) ->
          form(m)
              .map(f ->
                  Next.<Pad.Model, Pad.Msg>of(
                      dialog(
                          m,
                          new Form(
                              f.adding(),
                              f.name(),
                              f.detail(),
                              f.project(),
                              f.market(),
                              f.busy(),
                              f.error(),
                              text))))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Draft() ->
          form(m)
              .filter(f -> !f.busy() && f.adding().part().isPresent())
              .map(f -> submit(m, f, env, true))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Drafted(var made, var title, var prompt) -> {
        var opened = update(m, made, env);
        var started = Harness.start(opened.state(), title, made.root(), prompt, env);
        yield Next.of(started.state(), opened.cmd().combine(started.cmd()));
      }
      case Install(var market, var plugin) ->
          form(m)
              .filter(f -> !f.busy())
              .map(f -> {
                var agent = env.agent();
                var root = root(m);
                return Next.<Pad.Model, Pad.Msg>of(
                    dialog(m, f.busy(true)),
                    Cmd.perform(
                        () -> {
                          store(agent).install(market, plugin);
                          agent.reload();
                          return agent.setup(root);
                        },
                        r ->
                            r.fold(
                                s -> new Made(root, s, Optional.empty(), Optional.of(market)),
                                Refused::new)));
              })
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Made(var root, var setup, var open, var market) -> {
        var stored = m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup))));
        var shown =
            market.isPresent()
                ? form(stored)
                    .map(f ->
                        dialog(
                            stored,
                            new Form(
                                f.adding(), f.name(), "", f.project(), market.get(), false, "")))
                    .orElse(stored)
                : stored.harness(stored.harness().dialog(Optional.empty()));
        yield open.map(
                file -> Harness.update(shown, new Harness.OpenInEditor(file.toString()), env))
            .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(shown));
      }
      case Refused(var why) -> {
        var asking = removing(m);
        if (asking.isPresent()) {
          var r = asking.get();
          yield Next.of(m.harness(h.dialog(Optional.of(new Removing(r.row(), false, why)))));
        }
        yield form(m)
            .map(f -> Next.<Pad.Model, Pad.Msg>of(dialog(m, f.failed(why))))
            .orElseGet(() -> Toasts.show(m, Kit.Tone.ERROR, "Could not add it", why));
      }
      case Browse(var market) ->
          Next.of(dialog(m, new Form(Adding.PLUGIN, "", "", false, market, false, "")));
      case Update(var market) -> {
        var agent = env.agent();
        var root = root(m);
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  store(agent).refreshMarket(market);
                  agent.reload();
                  return new Updated(market, root, agent.setup(root));
                },
                r -> r.fold(u -> u, e -> new Failed("Could not update " + market, e))));
      }
      case Updated(var market, var root, var setup) ->
          Toasts.show(
              m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup)))),
              Kit.Tone.SUCCESS,
              "Updated " + market,
              setup.markets().stream()
                  .filter(s -> s.market().name().equals(market))
                  .findFirst()
                  .flatMap(PluginStore.Shelf::list)
                  .map(l -> l.plugins().size())
                  .map(n -> n == 1 ? "1 plugin" : n + " plugins")
                  .orElse(""));
      case Ask(var row) ->
          removable(row)
              ? Next.of(m.harness(h.dialog(Optional.of(new Removing(row, false, "")))))
              : Next.of(m);
      case Remove() ->
          removing(m)
              .filter(r -> !r.busy())
              .map(r -> remove(m, r, env))
              .orElseGet(() -> Next.<Pad.Model, Pad.Msg>of(m));
      case Removed(var what, var root, var setup) -> {
        var stored = m.harness(h.layout(h.layout().chat(h.layout().chat().setup(root, setup))));
        var closed =
            removing(stored).isPresent()
                ? stored.harness(stored.harness().dialog(Optional.empty()))
                : stored;
        yield Toasts.show(closed, Kit.Tone.SUCCESS, what, "");
      }
    };
  }

  private static Pad.Model shown(Pad.Model m, Shown s) {
    var h = m.harness();
    return m.harness(h.layout(h.layout().chat(h.layout().chat().customize(s))));
  }

  private static Optional<Removing> removing(Pad.Model m) {
    return m.harness().dialog().filter(Removing.class::isInstance).map(Removing.class::cast);
  }

  /** Removes what the dialog names off the UI thread, then reads the section again. */
  private static Next<Pad.Model, Pad.Msg> remove(Pad.Model m, Removing r, Pad.Env env) {
    var agent = env.agent();
    var shell = env.shell();
    var root = root(m);
    var what =
        switch (r.row()) {
          case Row.PluginRow p -> "Uninstalled " + p.name();
          case Row.MarketRow mk -> "Removed " + mk.name();
          case Row.ServerRow s -> "Removed " + s.name();
          case Row.PartRow p -> "Moved " + p.name() + " to the Trash";
        };
    var row = r.row();
    Cmd<Pad.Msg> work =
        Cmd.perform(
            () -> {
              switch (row) {
                case Row.PluginRow p -> store(agent).uninstall(p.id());
                case Row.MarketRow mk -> store(agent).removeMarket(mk.name());
                case Row.ServerRow s ->
                    forgetServer(
                        settings(agent), root, scope(s.whose()), s.name(), agent.secrets());
                case Row.PartRow p -> shell.trash(trashed(p));
              }
              agent.reload();
              return new Removed(what, root, agent.setup(root));
            },
            x -> x.fold(done -> done, Refused::new));
    return Next.of(m.harness(m.harness().dialog(Optional.of(new Removing(row, true, "")))), work);
  }

  /**
   * Takes the server {@code name} out of the settings file {@code file}, keeping all else it holds;
   * refuses a file it cannot read and a name it does not have. Writes a new file beside it, then
   * moves it in place.
   */
  static void removeServer(Path file, String name) throws IOException {
    if (!Files.isRegularFile(file)) {
      throw new IOException("There is no " + file.getFileName());
    }
    var text = Files.readString(file);
    if (McpServers.parseEither(text).servers().stream().noneMatch(s -> s.name().equals(name))) {
      throw new IOException("There is no server named " + name + " in " + file.getFileName());
    }
    var changed =
        McpServers.remove(text, name)
            .orElseThrow(() ->
                new IOException(
                    file.getFileName()
                        + " is not a JSON object with an mcpServers object; fix it first"));
    write(file, changed);
  }

  /** Where a server of {@code whose} is written. */
  static McpScope scope(AgentSetup.Whose whose) {
    return switch (whose) {
      case USER, PLUGIN -> McpScope.USER;
      case PROJECT -> McpScope.PROJECT;
      case LOCAL -> McpScope.LOCAL;
    };
  }

  /**
   * The file the server {@code name} of {@code scope} is in for the project {@code root}: for a
   * project, its {@code .mcp.json}, or its {@code .lotuspad/mcp.json} when only that one has it.
   */
  static Path serverFile(Path settings, Path root, McpScope scope, String name) throws IOException {
    var file = scope.file(settings, root);
    if (scope != McpScope.PROJECT || has(file, name)) {
      return file;
    }
    var own = root.toAbsolutePath().normalize().resolve(".lotuspad").resolve("mcp.json");
    return has(own, name) ? own : file;
  }

  private static boolean has(Path file, String name) throws IOException {
    return Files.isRegularFile(file)
        && McpServers.parseEither(Files.readString(file)).servers().stream()
            .anyMatch(s -> s.name().equals(name));
  }

  /**
   * Takes the server {@code name} out of {@code scope}'s file ({@link #serverFile}, {@link
   * #removeServer}), then deletes from {@code secrets} the secrets that were its own ({@link
   * McpScope#namespace}) and that no server left refers to, in the user's file, any project's local
   * file, or this project's files. A secret of another server it referred to is never deleted.
   */
  static void forgetServer(Path settings, Path root, McpScope scope, String name, Secrets secrets)
      throws IOException {
    var file = serverFile(settings, root, scope, name);
    var namespace = scope.namespace(root);
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    var refs = new HashSet<String>();
    McpServers.parseEither(text).servers().stream()
        .filter(s -> s.name().equals(name))
        .forEach(s ->
            References.secrets(s).stream()
                .filter(secret -> namespace.owns(name, secret))
                .forEach(refs::add));
    removeServer(file, name);
    for (var f : serverFiles(settings, root)) {
      if (Files.isRegularFile(f)) {
        McpServers.parseEither(Files.readString(f))
            .servers()
            .forEach(s -> refs.removeAll(References.secrets(s)));
      }
    }
    for (var secret : refs) {
      secrets.delete(References.SERVICE, secret);
    }
  }

  /**
   * Every file of servers whose secrets Lotuspad keeps that it can see from {@code root}: the
   * user's, each project's local file, and this project's {@code .mcp.json} and {@code
   * .lotuspad/mcp.json}.
   */
  static List<Path> serverFiles(Path settings, Path root) throws IOException {
    var out = new ArrayList<Path>();
    out.add(McpScope.USER.file(settings, root));
    var projects = settings.resolve("projects");
    if (Files.isDirectory(projects)) {
      try (var each = Files.list(projects)) {
        each.map(d -> d.resolve("mcp.json")).sorted().forEach(out::add);
      }
    }
    out.add(McpScope.PROJECT.file(settings, root));
    out.add(root.toAbsolutePath().normalize().resolve(".lotuspad").resolve("mcp.json"));
    return out;
  }

  private static void write(Path file, String text) throws IOException {
    Files.createDirectories(file.getParent());
    var next = file.resolveSibling(file.getFileName() + ".new");
    Files.writeString(next, text);
    Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  private static Optional<Form> form(Pad.Model m) {
    return m.harness().dialog().filter(Form.class::isInstance).map(Form.class::cast);
  }

  private static Pad.Model dialog(Pad.Model m, Form f) {
    return m.harness(m.harness().dialog(Optional.of(f)));
  }

  private static PluginStore store(AgentPort agent) throws IOException {
    return agent.plugins().orElseThrow(() -> new IOException("Plugins are not kept here"));
  }

  private static Path settings(AgentPort agent) throws IOException {
    return agent.settingsFolder().orElseThrow(() -> new IOException("Settings are not kept here"));
  }

  /**
   * Checks the dialog's fields, then makes what it asks for off the UI thread; a skill, command or
   * subagent made to be {@code drafted} goes on to a new session that writes it.
   */
  private static Next<Pad.Model, Pad.Msg> submit(
      Pad.Model m, Form f, Pad.Env env, boolean drafted) {
    var agent = env.agent();
    var root = root(m);
    Cmd<Pad.Msg> work;
    switch (f.adding()) {
      case MCP -> {
        return McpForm.open(m, env);
      }
      case SKILL, COMMAND, AGENT -> {
        var kind = f.adding().part().orElseThrow();
        var name = f.name().strip();
        var problem = NewParts.nameProblem(name);
        if (problem.isPresent()) {
          return Next.of(dialog(m, f.failed(problem.get())));
        }
        if (drafted && f.wish().isBlank()) {
          return Next.of(dialog(m, f.failed("Say what it should do, for the agent to draft it")));
        }
        if (drafted && !m.harness().ready()) {
          return Connect.ask(m, new Draft());
        }
        boolean project = f.project();
        var description = f.detail();
        var wish = f.wish();
        work =
            Cmd.perform(
                () -> {
                  var base = project ? root.resolve(".claude") : settings(agent);
                  var file = NewParts.file(kind, base, name);
                  if (Files.exists(file)) {
                    throw new IOException(file + " is there already");
                  }
                  Files.createDirectories(file.getParent());
                  Files.writeString(
                      file, NewParts.text(kind, name, description), StandardOpenOption.CREATE_NEW);
                  agent.reload();
                  var made = new Made(root, agent.setup(root), Optional.of(file), Optional.empty());
                  Msg next =
                      drafted
                          ? new Drafted(
                              made,
                              "Draft " + kind.label.toLowerCase(Locale.ROOT) + " " + name,
                              NewParts.prompt(kind, name, file, wish))
                          : made;
                  return next;
                },
                r -> r.fold(msg -> msg, Refused::new));
      }
      case PLUGIN -> {
        var text = f.detail().strip();
        if (text.isEmpty()) {
          return Next.of(dialog(m, f.failed("Give owner/repo, a git address, or a folder")));
        }
        work =
            Cmd.perform(
                () -> {
                  var added = store(agent).add(text);
                  agent.reload();
                  var setup = agent.setup(root);
                  return switch (added) {
                    case PluginStore.Added.Market(var shelf) ->
                        new Made(root, setup, Optional.empty(), Optional.of(shelf.market().name()));
                    case PluginStore.Added.Plugin p ->
                        new Made(root, setup, Optional.empty(), Optional.empty());
                  };
                },
                r -> r.fold(made -> made, Refused::new));
      }
      default -> throw new IllegalStateException();
    }
    return Next.of(dialog(m, f.busy(true)), work);
  }

  /**
   * Adds {@code server} to the settings file {@code file}, keeping all else it holds; refuses a
   * name it has, and a file it cannot read. Writes a new file beside it, then moves it in place.
   */
  static void addServer(Path file, McpServers.Server server) throws IOException {
    var text = Files.isRegularFile(file) ? Files.readString(file) : "";
    if (McpServers.parseEither(text).servers().stream()
        .anyMatch(s -> s.name().equals(server.name()))) {
      throw new IOException("There is a server named " + server.name() + " already");
    }
    var changed =
        McpServers.put(text, server)
            .orElseThrow(() ->
                new IOException(
                    file.getFileName()
                        + " is not a JSON object with an mcpServers object; fix it first"));
    write(file, changed);
  }

  // ---- the view
  // ----------------------------------------------------------------------------------

  /**
   * The section's body: what the shown session's provider gets (ADR 0082), a note on what it keeps
   * of its own, then the plugins, MCP servers, skills, commands and subagents.
   */
  static Node<Pad.Msg> body(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var chat = m.harness().layout().chat();
    var all = chat.setup(root(m));
    var setup = Target.of(chat.running().provider()).map(all::gets).orElse(all);
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    note(chat.running().provider())
        .ifPresent(n ->
            parts.add(
                ui.row(
                        k.icon(Icons.INFO, 13).color(t.mutedForeground()),
                        k.text(n, Type.XS).color(t.mutedForeground()).grow(1))
                    .gap(t.space(2))
                    .align(Align.START)
                    .key("note")));
    if (setup.isEmpty()) {
      parts.add(
          k.text(
                  "No plugins, MCP servers, skills or commands yet. Skills go in ~/.lotuspad/skills"
                      + " or the project's .claude/skills; MCP servers in ~/.lotuspad/mcp.json.",
                  Type.XS)
              .color(t.mutedForeground())
              .key("empty"));
    }
    var shown = chat.customize();
    if (!setup.plugins().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.PLUGINS,
              setup.plugins().size(),
              () ->
                  ui.column(
                          ui.each(
                              setup.plugins(),
                              AgentSetup.Plugin::id,
                              p -> plugin(k, setup, p, shown.hot())))
                      .gap(t.space(1))));
    }
    if (!setup.markets().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.MARKETS,
              setup.markets().size(),
              () ->
                  ui.column(
                          ui.each(
                              setup.markets(),
                              s -> s.market().name(),
                              s -> market(k, setup, s, shown.hot())))
                      .gap(t.space(0.5f))));
    }
    if (!setup.servers().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.SERVERS,
              setup.servers().size(),
              () ->
                  ui.column(
                          ui.each(
                              setup.servers(),
                              AgentSetup.Server::name,
                              s -> server(k, s, shown.hot())))
                      .gap(t.space(1))));
    }
    if (!setup.skills().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.SKILLS,
              setup.skills().size(),
              () ->
                  rows(
                      k,
                      Group.SKILLS,
                      NewParts.Kind.SKILL,
                      Icons.SPARKLES,
                      setup.skills(),
                      shown.hot())));
    }
    if (!setup.commands().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.COMMANDS,
              setup.commands().size(),
              () ->
                  rows(
                      k,
                      Group.COMMANDS,
                      NewParts.Kind.COMMAND,
                      Icons.HASH,
                      setup.commands(),
                      shown.hot())));
    }
    if (!setup.agents().isEmpty()) {
      parts.add(
          group(
              k,
              shown,
              Group.AGENTS,
              setup.agents().size(),
              () ->
                  rows(
                      k,
                      Group.AGENTS,
                      NewParts.Kind.AGENT,
                      Icons.BOT,
                      setup.agents(),
                      shown.hot())));
    }
    for (int i = 0; i < Math.min(3, setup.problems().size()); i++) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 13).color(t.warning()),
                  k.text(setup.problems().get(i), Type.XS).color(t.mutedForeground()).grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key("problem" + i));
    }
    return ui.column(parts).gap(t.space(3));
  }

  /**
   * What the panel says of what the backend keeps besides what Lotuspad hands it (ADR 0082); what
   * is listed is what it gets. Settings › Skills & MCP switches each item per provider.
   */
  static Optional<String> note(AgentSettings.Provider provider) {
    return switch (provider) {
      case CLAUDE_CODE ->
          Optional.of(
              "Claude Code gets what is listed here, and its own built-in skills. Your claude.ai"
                  + " connectors are not loaded. Switch items per provider in Settings › Skills &"
                  + " MCP.");
      case CODEX ->
          Optional.of(
              "Codex gets what is listed here but commands, which it has none of, and its own"
                  + " bundled plugins. Switch items per provider in Settings › Skills & MCP.");
      case OPENCODE ->
          Optional.of(
              "OpenCode reads its own MCP servers, skills and plugins from its own settings;"
                  + " Lotuspad does not hand it these yet, so what is listed is for the other"
                  + " agents.");
      case ANTHROPIC, OPENAI -> Optional.empty();
    };
  }

  // ---- the add dialog
  // ----------------------------------------------------------------------------

  /** The add dialog over the window. */
  static Node<Pad.Msg> dialog(Pad.Model m, Form f, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var cancel = new Harness.CloseDialog();
    var submit = new Submit();
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(
                k.icon(f.adding().icon, 18).color(t.mutedForeground()),
                k.text(title(f.adding()), Type.LG).fontWeight(FontWeight.SEMI_BOLD))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    parts.add(k.text(about(f.adding()), Type.SM).color(t.mutedForeground()).key("about"));
    if (f.adding() != Adding.PLUGIN) {
      parts.add(
          field(
                  k,
                  "Name",
                  k.input(
                      f.name(),
                      f.adding() == Adding.MCP ? "github" : "release-notes",
                      Name::new,
                      true,
                      Kit.Size.SM))
              .key("name"));
    }
    var second =
        switch (f.adding()) {
          case MCP ->
              field(
                  k,
                  "Command or address",
                  k.input(
                      f.detail(),
                      "npx -y @modelcontextprotocol/server-github  or  https://…/mcp",
                      Detail::new,
                      false,
                      Kit.Size.SM));
          case PLUGIN ->
              field(
                  k,
                  "From",
                  k.input(
                      f.detail(),
                      "owner/repo, a git address, or a folder",
                      Detail::new,
                      true,
                      Kit.Size.SM));
          case SKILL, COMMAND, AGENT ->
              field(
                  k,
                  "What it is for",
                  k.input(f.detail(), "One line the agent reads", Detail::new, false, Kit.Size.SM));
        };
    parts.add(second.key("detail"));
    if (f.adding().part().isPresent()) {
      parts.add(
          field(
                  k,
                  "For",
                  k.segmented(
                      k.segment("You · ~/.lotuspad", !f.project(), new Whose(false)),
                      k.segment("This project · .claude", f.project(), new Whose(true))))
              .key("whose"));
      parts.add(field(k, "What should it do?", wish(f, k)).key("wish"));
    }
    if (f.adding() == Adding.PLUGIN && !f.market().isEmpty()) {
      parts.add(shelf(m, f, k).key("shelf"));
    }
    if (!f.error().isEmpty()) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 14).color(t.destructive()),
                  k.text(f.error(), Type.SM).color(t.destructive()).grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key("error"));
    }
    var go =
        f.busy()
            ? k.button(
                f.adding() == Adding.PLUGIN ? "Adding…" : "Working…",
                submit,
                Kit.Variant.SECONDARY,
                Kit.Size.SM)
            : k.button(
                f.adding() == Adding.PLUGIN
                    ? "Add"
                    : f.adding().part().isPresent() ? "Create" : "Add",
                submit,
                Kit.Variant.PRIMARY,
                Kit.Size.SM);
    var drafts = !f.busy() && f.adding().part().isPresent();
    var draft =
        drafts
            ? k.button(
                "Draft with the agent",
                new Draft(),
                f.wish().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                Kit.Size.SM)
            : ui.row();
    if (drafts && !f.wish().isBlank()) {
      go = k.button("Create", submit, Kit.Variant.SECONDARY, Kit.Size.SM);
    }
    parts.add(
        ui.row(
                f.busy() ? k.spinner(14, t.mutedForeground()) : ui.row(),
                ui.spacer(),
                k.button(
                    f.market().isEmpty() ? "Cancel" : "Done",
                    cancel,
                    Kit.Variant.GHOST,
                    Kit.Size.SM),
                go,
                draft)
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(130))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("enter", submit)
            .onKey("escape", cancel);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  /**
   * The multi-line field where the user says what a new part should do, for the agent to draft it;
   * ⌘↩ drafts.
   */
  private static Node<Pad.Msg> wish(Form f, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    float size = t.size(Type.SM);
    int lines = Math.clamp(f.wish().split("\n", -1).length, 3, 8);
    var editor =
        ui.editor(f.wish(), Wish::new)
            .label("What should it do?")
            .lineNumbers(false)
            .style(
                Style.empty()
                    .fontFamily(t.fonts().sans())
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .captures(Map.of("mod-enter", new Draft()))
            .key("wish-editor");
    var hint =
        f.wish().isEmpty()
            ? ui.column(
                    k.text("Describe it, and the agent drafts the file (⌘↩)", Type.SM)
                        .color(t.mutedForeground())
                        .maxLines(1))
                .padding(Insets.of(0, 0, 0, size * 0.6f))
            : ui.row();
    Node<Pad.Msg> field = ui.stack(hint, editor);
    return ui.column(field)
        .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
        .radius(t.radiusMd())
        .border(1, t.fieldBorder())
        .background(t.fieldBackground());
  }

  /**
   * The dialog that asks before {@code r}'s row is removed: what goes, what stays, and whether it
   * can come back.
   */
  static Node<Pad.Msg> confirm(Removing r, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var cancel = new Harness.CloseDialog();
    var go = new Remove();
    var asked = asking(r.row());
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    parts.add(
        ui.row(
                k.icon(Icons.TRASH, 18).color(t.destructive()),
                k.text(asked.title(), Type.LG).fontWeight(FontWeight.SEMI_BOLD).grow(1).width(0))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    parts.add(k.text(asked.about(), Type.SM).color(t.mutedForeground()).key("about"));
    if (!r.error().isEmpty()) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 14).color(t.destructive()),
                  k.text(r.error(), Type.SM).color(t.destructive()).grow(1))
              .gap(t.space(2))
              .align(Align.START)
              .key("error"));
    }
    parts.add(
        ui.row(
                r.busy() ? k.spinner(14, t.mutedForeground()) : ui.row(),
                ui.spacer(),
                k.button("Cancel", cancel, Kit.Variant.GHOST, Kit.Size.SM),
                k.button(
                    r.busy() ? "Working…" : asked.button(),
                    go,
                    r.busy() ? Kit.Variant.SECONDARY : Kit.Variant.DESTRUCTIVE,
                    Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(6))
            .width(t.space(110))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("enter", go)
            .onKey("escape", cancel);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  /** What the removal dialog says about a row. */
  record Asked(String title, String about, String button) {}

  static Asked asking(Row row) {
    return switch (row) {
      case Row.PluginRow p ->
          new Asked(
              "Uninstall " + p.name() + "?",
              "Its skills, commands, subagents and MCP servers go with it, and so does what it"
                  + " kept. You can install it again from its marketplace.",
              "Uninstall");
      case Row.MarketRow mk ->
          new Asked(
              "Remove the marketplace " + mk.name() + "?",
              "The plugins installed from it stay installed and keep working; you cannot install"
                  + " more from it until you add it again.",
              "Remove");
      case Row.ServerRow s ->
          new Asked(
              "Remove the MCP server " + s.name() + "?",
              "It is taken out of "
                  + switch (scope(s.whose())) {
                    case USER -> "~/.lotuspad/mcp.json";
                    case PROJECT -> "the project's .mcp.json";
                    case LOCAL -> "this project's local mcp.json";
                  }
                  + ", and the secrets it kept in the secret store are deleted; everything else in"
                  + " the file stays. The agent stops using it with its next request.",
              "Remove");
      case Row.PartRow p -> {
        var what =
            switch (p.kind()) {
              case SKILL -> "skill";
              case COMMAND -> "command";
              case AGENT -> "subagent";
            };
        var gone = trashed(p);
        yield new Asked(
            "Move the " + what + " " + p.name() + " to the Trash?",
            (gone.equals(p.file()) ? "The file " : "The folder ")
                + gone
                + (gone.equals(p.file()) ? " goes" : " and all it holds go")
                + " to the Trash, where you can restore it.",
            "Move to Trash");
      }
    };
  }

  private static String title(Adding a) {
    return switch (a) {
      case MCP -> "Add MCP Server";
      case SKILL -> "New Skill";
      case COMMAND -> "New Command";
      case AGENT -> "New Subagent";
      case PLUGIN -> "Add Plugins";
    };
  }

  private static String about(Adding a) {
    return switch (a) {
      case MCP ->
          "A command Lotuspad starts, or an address it calls. It goes in ~/.lotuspad/mcp.json, and"
              + " the agent connects with its next request.";
      case SKILL ->
          "Instructions the agent loads when a task needs them. The file opens for you to write,"
              + " or the agent drafts it from what you describe.";
      case COMMAND ->
          "A prompt you start with /name in the composer. The file opens for you to write, or the"
              + " agent drafts it from what you describe.";
      case AGENT ->
          "A helper the agent can hand a focused task to. The file opens for you to write, or the"
              + " agent drafts it from what you describe.";
      case PLUGIN ->
          "A marketplace in the Claude Code format (owner/repo or a git address) lists plugins to"
              + " install; a folder with a plugin installs it.";
    };
  }

  private static Node.Box<Pad.Msg> field(Kit<Pad.Msg> k, String label, Node<Pad.Msg> control) {
    return k.ui()
        .column(
            k.text(label, Type.XS)
                .fontWeight(FontWeight.MEDIUM)
                .color(k.theme().mutedForeground())
                .key("label"),
            control.key("control"))
        .gap(k.theme().space(1.5f));
  }

  /** The marketplace just added: its plugins, each installed or with Install. */
  private static Node<Pad.Msg> shelf(Pad.Model m, Form f, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var setup = m.harness().layout().chat().setup(root(m));
    var shelf =
        setup.markets().stream().filter(s -> s.market().name().equals(f.market())).findFirst();
    var entries =
        shelf.flatMap(PluginStore.Shelf::list).map(Plugins.Marketplace::plugins).orElse(List.of());
    var rows =
        ui.column(
                ui.each(
                    entries,
                    Plugins.Entry::name,
                    e -> {
                      boolean installed =
                          setup.plugins().stream()
                              .anyMatch(
                                  p -> p.name().equals(e.name()) && p.market().equals(f.market()));
                      boolean unsupported = e.source() instanceof Plugins.Unsupported;
                      Node<Pad.Msg> action =
                          installed
                              ? k.text("Installed", Type.XS).color(t.success())
                              : unsupported
                                  ? k.text("Not supported", Type.XS).color(t.mutedForeground())
                                  : k.button(
                                      "Install",
                                      new Install(f.market(), e.name()),
                                      Kit.Variant.OUTLINE,
                                      Kit.Size.XS);
                      return ui.row(
                              ui.column(
                                      k.text(e.name(), Type.SM)
                                          .color(t.foreground())
                                          .maxLines(1)
                                          .key("name"),
                                      k.text(e.description(), Type.XS)
                                          .color(t.mutedForeground())
                                          .maxLines(2)
                                          .key("about"))
                                  .gap(t.space(0.5f))
                                  .grow(1)
                                  .width(0),
                              action)
                          .gap(t.space(3))
                          .align(Align.CENTER)
                          .padding(Insets.symmetric(t.space(1.5f), t.space(2)));
                    }))
            .gap(t.space(0.5f))
            .scrollY()
            .maxHeight(t.space(70));
    return ui.column(
            k.text(
                    f.market()
                        + " · "
                        + entries.size()
                        + (entries.size() == 1 ? " plugin" : " plugins"),
                    Type.XS)
                .fontWeight(FontWeight.SEMI_BOLD)
                .color(t.mutedForeground())
                .key("head"),
            rows.key("rows"))
        .gap(t.space(1.5f))
        .padding(t.space(2))
        .radius(t.radiusMd())
        .border(1, t.border());
  }

  /**
   * A group of rows under a title that folds it: a chevron, the title and how many rows. The rows
   * are built only while it shows them.
   */
  private static Node.Keyed<Pad.Msg> group(
      Kit<Pad.Msg> k, Shown shown, Group g, int count, Supplier<Node<Pad.Msg>> rows) {
    var t = k.theme();
    boolean open = open(shown, g, count);
    var head =
        k.item(
                Kit.Size.XS,
                false,
                List.of(
                    k.icon(open ? Icons.CHEVRON_DOWN : Icons.CHEVRON_RIGHT, 12)
                        .color(t.mutedForeground()),
                    k.text(g.title, Type.XS)
                        .fontWeight(FontWeight.SEMI_BOLD)
                        .color(t.mutedForeground())
                        .noWrap(),
                    k.text(String.valueOf(count), Type.XS)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .grow(1)))
            .onPress(new Fold(g))
            .key("title");
    var body =
        k.ui().column(open ? List.of(head, rows.get().key("rows")) : List.of(head)).gap(t.space(1));
    return body.key(g.key());
  }

  /**
   * What ends a row that can be removed: its trash button while the pointer is on the row, else a
   * cell of the same size so the row does not move; nothing for a row that cannot be removed.
   */
  private static Node<Pad.Msg> trash(
      Kit<Pad.Msg> k, Group g, String id, String name, Row row, Optional<String> hot) {
    var ui = k.ui();
    if (!removable(row)) {
      return ui.row();
    }
    var cell = k.metrics(Kit.Size.XS).height();
    return hot.filter(g.row(id)::equals).isPresent()
        ? k.iconButton(Icons.TRASH, new Ask(row), Kit.Size.XS, "Remove " + name)
        : ui.row().width(cell).height(cell);
  }

  private static Node<Pad.Msg> plugin(
      Kit<Pad.Msg> k, AgentSetup setup, AgentSetup.Plugin p, Optional<String> hot) {
    var ui = k.ui();
    var t = k.theme();
    var gives = p.enabled() ? setup.gives(p.name()) : "Off";
    var about = gives.isEmpty() ? p.description() : gives;
    var head =
        ui.row(
                k.text(p.name(), Type.SM)
                    .color(p.enabled() ? t.foreground() : t.mutedForeground())
                    .maxLines(1)
                    .giveUp(1),
                k.text(
                        p.market().isEmpty()
                            ? p.version()
                            : "@" + p.market() + (p.version().isEmpty() ? "" : " · " + p.version()),
                        Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .giveUp(2)
                    .grow(1),
                trash(
                    k,
                    Group.PLUGINS,
                    p.id(),
                    p.name(),
                    new Row.PluginRow(p.id(), p.name(), p.enabled()),
                    hot),
                more(k, new Row.PluginRow(p.id(), p.name(), p.enabled()), "More for " + p.name()),
                k.toggle(p.enabled(), new Turn(p.id(), !p.enabled()), p.name()))
            .gap(t.space(2))
            .align(Align.CENTER);
    var lines = new ArrayList<Node.Keyed<Pad.Msg>>();
    lines.add(head.key("head"));
    if (!about.isEmpty()) {
      lines.add(k.text(about, Type.XS).color(t.mutedForeground()).maxLines(2).key("about"));
    }
    if (!p.unused().isEmpty()) {
      lines.add(
          k.text("Not used here: " + String.join(", ", p.unused()), Type.XS)
              .color(t.mutedForeground())
              .maxLines(1)
              .key("unused"));
    }
    var row = new Row.PluginRow(p.id(), p.name(), p.enabled());
    return ui.column(lines)
        .gap(t.space(0.5f))
        .padding(Insets.symmetric(t.space(1), t.space(2)))
        .onHoverChange(over -> new Hot(Group.PLUGINS.row(p.id()), over))
        .onContextMenu(at -> new Menus.ShowMenu(new Menus.AgentRow(row), at));
  }

  /** A button that opens the menu of {@code row}. */
  private static Node<Pad.Msg> more(Kit<Pad.Msg> k, Row row, String tip) {
    return k.iconMenuButton(
            Icons.ELLIPSIS, at -> new Menus.ShowMenu(new Menus.AgentRow(row), at), Kit.Size.XS)
        .tooltip(tip);
  }

  /**
   * A marketplace: how many plugins it lists, or why it cannot be read; a press lists them to
   * install.
   */
  private static Node<Pad.Msg> market(
      Kit<Pad.Msg> k, AgentSetup setup, PluginStore.Shelf s, Optional<String> hot) {
    var ui = k.ui();
    var t = k.theme();
    var name = s.market().name();
    var listed = s.list().map(l -> l.plugins().size());
    long installed = setup.plugins().stream().filter(p -> p.market().equals(name)).count();
    var status =
        listed
            .map(n ->
                (n == 1 ? "1 plugin" : n + " plugins")
                    + (installed > 0 ? " · " + installed + " installed" : ""))
            .orElse(s.problems().isEmpty() ? "Cannot be read" : s.problems().getFirst());
    var row = new Row.MarketRow(name);
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.icon(Icons.PACKAGE, 13).color(t.mutedForeground()),
                k.text(name, Type.SM).color(t.foreground()).maxLines(1).giveUp(1),
                k.text(status, Type.XS)
                    .color(listed.isPresent() ? t.mutedForeground() : t.warning())
                    .maxLines(1)
                    .giveUp(2)
                    .grow(1),
                trash(k, Group.MARKETS, name, name, row, hot),
                more(k, row, "More for " + name)))
        .onPress(new Browse(name))
        .onHoverChange(over -> new Hot(Group.MARKETS.row(name), over))
        .onContextMenu(at -> new Menus.ShowMenu(new Menus.AgentRow(row), at))
        .tooltip(s.market().where());
  }

  private static Node<Pad.Msg> server(Kit<Pad.Msg> k, AgentSetup.Server s, Optional<String> hot) {
    var ui = k.ui();
    var t = k.theme();
    Color dot =
        switch (s.state()) {
          case CONNECTED -> t.success();
          case FAILED -> t.destructive();
          case WAITING -> t.border();
        };
    var status =
        switch (s.state()) {
          case CONNECTED -> s.tools().size() == 1 ? "1 tool" : s.tools().size() + " tools";
          case FAILED -> s.why();
          case WAITING -> "Starts with the next request";
        };
    var menu = new Row.ServerRow(s.name(), s.origin().whose());
    var row =
        ui.row(
                ui.row().width(7).height(7).radius(4).background(dot),
                k.text(s.shortName(), Type.SM).color(t.foreground()).maxLines(1).giveUp(1),
                k.text(s.origin().label(), Type.XS)
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .giveUp(2)
                    .grow(1),
                k.text(status, Type.XS)
                    .color(
                        s.state() == AgentSetup.State.FAILED
                            ? t.destructive()
                            : t.mutedForeground())
                    .maxLines(1)
                    .giveUp(3),
                trash(k, Group.SERVERS, s.name(), s.shortName(), menu, hot))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var shown =
        row.onHoverChange(over -> new Hot(Group.SERVERS.row(s.name()), over))
            .onContextMenu(at -> new Menus.ShowMenu(new Menus.AgentRow(menu), at));
    return s.state() == AgentSetup.State.CONNECTED
        ? shown.tooltip(String.join(", ", s.tools()))
        : s.state() == AgentSetup.State.FAILED ? shown.tooltip(s.why()) : shown;
  }

  private static Node<Pad.Msg> rows(
      Kit<Pad.Msg> k,
      Group g,
      NewParts.Kind kind,
      Icon icon,
      List<AgentSetup.Part> parts,
      Optional<String> hot) {
    var ui = k.ui();
    var t = k.theme();
    return ui.column(
        ui.each(
            parts,
            p -> p.name() + "@" + p.file(),
            p -> {
              var row = new Row.PartRow(kind, p.name(), p.file(), p.origin().whose());
              var id = p.name() + "@" + p.file();
              return k.item(
                      Kit.Size.SM,
                      false,
                      List.of(
                          k.icon(icon, 13).color(t.mutedForeground()),
                          k.text(p.name(), Type.SM).color(t.foreground()).maxLines(1).giveUp(1),
                          k.text(p.origin().label(), Type.XS)
                              .color(t.mutedForeground())
                              .maxLines(1)
                              .giveUp(2)
                              .grow(1),
                          trash(k, g, id, p.name(), row, hot)))
                  .onPress(new OpenPart(p.file()))
                  .onHoverChange(over -> new Hot(g.row(id), over))
                  .onContextMenu(at -> new Menus.ShowMenu(new Menus.AgentRow(row), at))
                  .tooltip(p.description().isEmpty() ? p.file().toString() : p.description());
            }));
  }
}
