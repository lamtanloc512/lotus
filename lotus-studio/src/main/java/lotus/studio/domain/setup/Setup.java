package lotus.studio.domain.setup;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import lotus.agent.McpServers;
import lotus.agent.McpStatus;
import lotus.agent.secrets.Secrets;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Import;
import lotus.agent.setup.Item;
import lotus.agent.setup.McpScope;
import lotus.agent.setup.Origin;
import lotus.agent.setup.Snapshot;
import lotus.agent.setup.Switches;
import lotus.agent.setup.Target;

/**
 * Settings › Skills &amp; MCP (ADR 0082): what the setup store holds for the open folder and how it
 * is switched, and the MCP server dialog while it is open. Value type; every change is a new value.
 *
 * <p>The page shows every MCP server, plugin, skill, command and subagent with where it came from,
 * and a switch per target ({@link Target}: Studio's own agent, Claude Code, Codex): for every
 * project, or for this one. A row's switch for the project scope reaches its own layer; one that
 * only inherits shows the global value.
 *
 * <p>Laws ({@code SetupLawsTest}): {@link #rows} names each item once and only names holding the
 * filter; the global scope shows none of the project's items, and the project scope shows them;
 * clearing the filter gives the unfiltered rows back; a switch read in the global scope is the
 * snapshot's own answer for the global layers; one field of the dialog changes and the others stay
 * as they were; closing the dialog changes nothing else in the page; a server's draft tries as that
 * server.
 *
 * @param scope whether the switches shown are every project's or this one's
 * @param filter the name filter, blank for none
 * @param snapshot what the store holds, as it was last read
 * @param form the MCP server dialog, while it is open
 * @param removing the MCP server the page asks before removing, while it asks
 * @param plan what an import would copy in, while the page shows it before it is applied
 * @param signIns how Claude Code's MCP servers stand in the open folder, and the sign-in running
 * @param reading whether the store is being read
 * @param error what the last write could not do, or {@code ""}
 */
public record Setup(
    Scope scope,
    String filter,
    Snapshot snapshot,
    Optional<Form> form,
    Optional<String> removing,
    Optional<Import.Plan> plan,
    SignIns signIns,
    boolean reading,
    String error) {

  /** Nothing read yet: no items, no dialog. */
  public static final Setup NONE =
      new Setup(
          Scope.GLOBAL,
          "",
          Snapshot.EMPTY,
          Optional.empty(),
          Optional.empty(),
          Optional.empty(),
          SignIns.NONE,
          false,
          "");

  public Setup {
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(filter, "filter");
    Objects.requireNonNull(snapshot, "snapshot");
    Objects.requireNonNull(form, "form");
    Objects.requireNonNull(removing, "removing");
    Objects.requireNonNull(plan, "plan");
    Objects.requireNonNull(signIns, "signIns");
    Objects.requireNonNull(error, "error");
  }

  /** Which layer's switches the page shows. */
  public enum Scope {
    /** {@code ~/.lotuspad/setup.json}, for every project. */
    GLOBAL("Global"),
    /** The project's {@code .lotuspad/setup.json}, over the global one. */
    PROJECT("This project");

    private final String title;

    Scope(String title) {
      this.title = title;
    }

    /** Its name on the page. */
    public String title() {
      return title;
    }
  }

  /** This page showing {@code s}'s layer. */
  public Setup scope(Scope s) {
    return new Setup(s, filter, snapshot, form, removing, plan, signIns, reading, error);
  }

  /** This page with {@code q} typed in its filter. */
  public Setup filter(String q) {
    return new Setup(scope, q, snapshot, form, removing, plan, signIns, reading, error);
  }

  /** This page on {@code s} as read now: nothing being read, no error. */
  public Setup snapshot(Snapshot s) {
    return new Setup(scope, filter, s, form, removing, plan, signIns, false, "");
  }

  /** This page with {@code f} open, or with its dialog closed. */
  public Setup form(Optional<Form> f) {
    return new Setup(scope, filter, snapshot, f, removing, plan, signIns, reading, error);
  }

  /** This page with {@code f} open. */
  public Setup form(Form f) {
    return form(Optional.of(f));
  }

  /** This page asking before {@code name} is removed, or asking nothing. */
  public Setup removing(Optional<String> name) {
    return new Setup(scope, filter, snapshot, form, name, plan, signIns, reading, error);
  }

  /** This page showing what an import of {@code p} would copy, or showing no import. */
  public Setup plan(Optional<Import.Plan> p) {
    return new Setup(scope, filter, snapshot, form, removing, p, signIns, reading, error);
  }

  /** This page with how Claude Code's servers stand, and the sign-in running. */
  public Setup signIns(SignIns s) {
    return new Setup(scope, filter, snapshot, form, removing, plan, s, reading, error);
  }

  /** This page being read, or done being read. */
  public Setup reading(boolean r) {
    return new Setup(scope, filter, snapshot, form, removing, plan, signIns, r, error);
  }

  /** This page saying what the last write could not do, or nothing. */
  public Setup error(String e) {
    return new Setup(scope, filter, snapshot, form, removing, plan, signIns, reading, e);
  }

  /** The layers the shown scope reads: the global ones, or every one with the project's last. */
  public Switches layers() {
    return scope == Scope.PROJECT ? snapshot.layers() : snapshot.globalLayers();
  }

  /**
   * Every item the page lists, in the snapshot's order: each once, none of the project's in the
   * global scope, and only names holding {@link #filter}.
   */
  public List<Effective.Entry> rows() {
    var out = new ArrayList<Effective.Entry>();
    var seen = new HashSet<Item>();
    var q = filter.strip().toLowerCase(Locale.ROOT);
    for (var e : snapshot.inventory()) {
      if (!seen.add(e.item())) {
        continue;
      }
      if (scope == Scope.GLOBAL && e.origin() == Origin.PROJECT) {
        continue;
      }
      if (!q.isEmpty() && !e.item().name().toLowerCase(Locale.ROOT).contains(q)) {
        continue;
      }
      out.add(e);
    }
    return out;
  }

  /** The MCP server called {@code name}, if the page lists one. */
  public Optional<Effective.Entry> server(String name) {
    return rows().stream()
        .filter(e -> e.item().kind() == Item.Kind.MCP && e.item().name().equals(name))
        .findFirst();
  }

  /** Whether {@code target} gets {@code e} in the shown scope. */
  public boolean on(Effective.Entry e, Target target) {
    return Effective.on(e, layers(), target);
  }

  /** Whether the shown scope's own layer names {@code item} for {@code target}. */
  public boolean own(Item item, Target target) {
    var own = scope == Scope.PROJECT ? snapshot.project() : snapshot.globalLayers();
    return own.get(item, target).isPresent();
  }

  /**
   * Whether {@code target} may be handed a {@code kind} at all: Codex runs no commands or hooks.
   */
  public static boolean offered(Item.Kind kind, Target target) {
    return target != Target.CODEX || kind != Item.Kind.COMMAND && kind != Item.Kind.HOOK;
  }

  /** {@code target}'s name on the page: Studio's own agent is not Lotuspad. */
  public static String title(Target target) {
    return target == Target.LOTUS ? "Studio" : target.title();
  }

  /** Where an item came from, as the page says it: made here, not in Lotuspad. */
  public static String title(Origin origin) {
    return origin == Origin.LOTUS ? "Studio" : origin.title();
  }

  /** Where a server of {@code scope} is written, in a few words: Studio's folder is its own. */
  public static String about(McpScope scope) {
    return switch (scope) {
      case USER -> "Studio's mcp.json · all projects";
      case PROJECT -> ".mcp.json · shared through git";
      case LOCAL -> "this project, only you";
    };
  }

  /**
   * Where a server {@code e} may be written, if it may be: a plugin's parts are never written here,
   * and an imported one goes in the user's file.
   */
  public static Optional<McpScope> writable(Effective.Entry e) {
    if (e.inPlugin() || e.item().kind() != Item.Kind.MCP) {
      return Optional.empty();
    }
    return switch (e.origin()) {
      case LOTUS, CLAUDE_CODE, CODEX -> Optional.of(McpScope.USER);
      case PROJECT -> Optional.of(McpScope.PROJECT);
      case LOCAL -> Optional.of(McpScope.LOCAL);
      case PLUGIN -> Optional.empty();
    };
  }

  /** The server {@code e} is made of, when it is one. */
  public static Optional<McpServers.Server> serverOf(Effective.Entry e) {
    return e.payload() instanceof Effective.Payload.Server(var s)
        ? Optional.of(s)
        : Optional.empty();
  }

  /**
   * How Claude Code's MCP servers stand in the open folder, as Claude Code last said, and the
   * sign-in running: empty before it is asked, which is not the same as a list with no servers.
   *
   * @param known the servers as Claude Code said them, when it was asked
   * @param checking whether it is being asked
   * @param busy the server being signed in to
   */
  public record SignIns(Optional<List<McpStatus>> known, boolean checking, Optional<String> busy) {

    /** Nothing asked yet. */
    public static final SignIns NONE = new SignIns(Optional.empty(), false, Optional.empty());

    public SignIns {
      Objects.requireNonNull(known, "known");
      Objects.requireNonNull(busy, "busy");
    }

    /** This with what Claude Code said, no longer asking. */
    public SignIns seen(List<McpStatus> servers) {
      return new SignIns(Optional.of(List.copyOf(servers)), false, busy);
    }

    /** This asking, or done asking. */
    public SignIns checking(boolean c) {
      return new SignIns(known, c, busy);
    }

    /** This with {@code server} being signed in to, or with none. */
    public SignIns busy(Optional<String> server) {
      return new SignIns(known, checking, server);
    }

    /** The servers that wait for a sign-in, in Claude Code's order. */
    public List<McpStatus> waiting() {
      return known.orElse(List.of()).stream().filter(McpStatus::needsSignIn).toList();
    }

    /** Whether Claude Code said anything about this folder. */
    public boolean knows() {
      return known.isPresent();
    }
  }

  /** Where the dialog stands. */
  public sealed interface Phase {
    /** Being filled in. */
    record Editing() implements Phase {}

    /** Connecting as the agent would, before saving. */
    record Testing() implements Phase {}

    /** It answered with {@code tools}; {@code saved} once it is written. */
    record Connected(List<String> tools, boolean saved) implements Phase {
      public Connected {
        tools = List.copyOf(tools);
      }
    }

    /** It did not answer: why, and the last lines it wrote to its error stream. */
    record Failed(String error, List<String> stderr) implements Phase {
      public Failed {
        Objects.requireNonNull(error, "error");
        stderr = List.copyOf(stderr);
      }
    }
  }

  /**
   * The MCP server dialog: the server as typed, the Paste field as typed, where it stands, whether
   * it is being written, and what the page says of it.
   *
   * @param draft the server as typed
   * @param paste the Paste field as typed
   * @param phase where it stands
   * @param attempt the attempt a probe's answer must carry to count
   * @param where where secrets are kept, as {@link Secrets#where} says
   * @param error why the last try failed or what is wrong with the fields, or {@code ""}
   * @param editing the server being replaced, when the dialog edits one rather than adding one
   * @param saving whether it is being written
   */
  public record Form(
      McpDraft draft,
      String paste,
      Phase phase,
      int attempt,
      String where,
      String error,
      Optional<String> editing,
      boolean saving) {

    /** A dialog for a server not typed yet. */
    public static final Form EMPTY =
        new Form(
            McpDraft.EMPTY,
            "",
            new Phase.Editing(),
            0,
            "the keychain",
            "",
            Optional.empty(),
            false);

    public Form {
      Objects.requireNonNull(draft, "draft");
      Objects.requireNonNull(paste, "paste");
      Objects.requireNonNull(phase, "phase");
      Objects.requireNonNull(where, "where");
      Objects.requireNonNull(error, "error");
      Objects.requireNonNull(editing, "editing");
    }

    /** This with {@code d} as typed: back to Editing, a new attempt, no error. */
    public Form edited(McpDraft d, String p) {
      return new Form(d, p, new Phase.Editing(), attempt + 1, where, "", editing, false);
    }

    /** This with {@code d} as typed, the Paste field as it was. */
    public Form draft(McpDraft d) {
      return edited(d, paste);
    }

    /**
     * This with {@code d} as it now is, the attempt and the phase kept: a value shown or hidden.
     */
    public Form shown(McpDraft d) {
      return new Form(d, paste, phase, attempt, where, error, editing, saving);
    }

    public Form paste(String p) {
      return new Form(draft, p, phase, attempt, where, error, editing, saving);
    }

    public Form phase(Phase p) {
      return new Form(draft, paste, p, attempt, where, error, editing, saving);
    }

    public Form where(String w) {
      return new Form(draft, paste, phase, attempt, w, error, editing, saving);
    }

    public Form error(String why) {
      return new Form(draft, paste, phase, attempt, where, why, editing, saving);
    }

    public Form saving(boolean s) {
      return new Form(draft, paste, phase, attempt, where, s ? "" : error, editing, s);
    }

    /** Whether it is connecting. */
    public boolean testing() {
      return phase instanceof Phase.Testing;
    }

    /** Whether it was connected and written. */
    public boolean done() {
      return phase instanceof Phase.Connected(var tools, var saved) && saved;
    }

    /** Whether it was refused by the connection. */
    public boolean failed() {
      return phase instanceof Phase.Failed;
    }

    /** The draft of a server being edited, its fields loaded, the dialog open. */
    public static Form editing(String name, McpDraft draft, String where) {
      return new Form(draft, "", new Phase.Editing(), 0, where, "", Optional.of(name), false);
    }
  }
}
