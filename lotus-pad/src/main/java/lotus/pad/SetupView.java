package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.McpStatus;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.Origin;
import lotus.agent.setup.Target;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Next;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.pad.agent.AgentSetup;

/**
 * Settings › Skills & MCP (ADR 0082): every MCP server, plugin, skill, command and subagent
 * Lotuspad keeps, where each came from, and a switch per target (Lotuspad's own agent, Claude Code,
 * Codex), for every project or for this one. The rows come from the shown folder's {@link
 * AgentSetup}, read as the Customize section reads it; a switch writes {@code setup.json} off the
 * UI thread and reads the folder again. A group lists at most {@value #SHOWN} rows; the filter
 * finds the rest.
 */
final class SetupView {

  private SetupView() {}

  /**
   * The draft key the page keeps its scope under in {@link Settings.Open#drafts()}: {@code project}
   * or absent.
   */
  static final String SCOPE = "agent.setup.scope";

  /** The draft key of the page's filter. */
  static final String FILTER = "agent.setup.filter";

  /** The most rows a group shows. */
  static final int SHOWN = 60;

  /** What the page is told. */
  sealed interface Msg extends Pad.Msg {}

  /** Show and switch the project's layer, or the global one. */
  record Scope(boolean project) implements Msg {}

  /** The filter as typed. */
  record Filter(String text) implements Msg {}

  /**
   * Switch {@code item} {@code on} for {@code target}, in the project's layer or the global one.
   */
  record Flip(Item item, Target target, boolean on, boolean project) implements Msg {}

  /** Let {@code item} inherit the global switches again in this project. */
  record Inherit(Item item) implements Msg {}

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    return switch (msg) {
      case Scope(var project) -> Next.of(typed(m, SCOPE, project ? "project" : null));
      case Filter(var text) -> Next.of(typed(m, FILTER, text.isEmpty() ? null : text));
      case Flip(var item, var target, var on, var project) ->
          write(m, env, item, Optional.of(target), Optional.of(on), project);
      case Inherit(var item) -> write(m, env, item, Optional.empty(), Optional.empty(), true);
    };
  }

  private static Pad.Model typed(Pad.Model m, String key, String value) {
    return m.harness()
        .dialog()
        .filter(Settings.Open.class::isInstance)
        .map(Settings.Open.class::cast)
        .map(o -> m.harness(m.harness().dialog(Optional.of(o.typed(key, value)))))
        .orElse(m);
  }

  private static Next<Pad.Model, Pad.Msg> write(
      Pad.Model m,
      Pad.Env env,
      Item item,
      Optional<Target> target,
      Optional<Boolean> on,
      boolean project) {
    var agent = env.agent();
    var store = agent.setupStore();
    if (store.isEmpty()) {
      return Toasts.show(m, Kit.Tone.ERROR, "The agent's setup is not kept here", item.name());
    }
    var root = Customize.root(m);
    return Next.of(
        m,
        Cmd.perform(
            () -> {
              store.get().set(project ? Optional.of(root) : Optional.empty(), item, target, on);
              agent.reload();
              return agent.setup(root);
            },
            r ->
                r.fold(
                    s -> new Customize.Was(root, s),
                    e -> new Customize.Failed("Could not switch " + item.name(), e))));
  }

  /** Whether the page shows the project's layer. */
  static boolean project(Settings.Open o) {
    return "project".equals(o.drafts().get(SCOPE));
  }

  /** The page. */
  static List<Node<Pad.Msg>> page(Pad.Model m, Settings.Open o, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var root = Customize.root(m);
    var setup = m.harness().layout().chat().setup(root);
    boolean project = project(o);
    var filter = o.drafts().getOrDefault(FILTER, "").strip().toLowerCase(Locale.ROOT);
    var out = new ArrayList<Node<Pad.Msg>>();
    out.add(
        k.text(
                "Lotuspad keeps the MCP servers, plugins, skills, commands and subagents every"
                    + " agent may use. Claude Code and Codex get only what is switched on for them"
                    + " here, and what they had was imported. Your claude.ai connectors (Gmail,"
                    + " Drive and the like) live in your Claude account: they cannot be copied, and"
                    + " Claude Code does not load them here.",
                Type.XS)
            .color(t.mutedForeground()));
    var signIns = m.harness().layout().chat().signIns();
    out.add(claude(k, root, signIns));
    var scope =
        k.segmented(
            k.segment("Global", !project, new Scope(false), Kit.Size.XS),
            k.segment("This project", project, new Scope(true), Kit.Size.XS));
    var add = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var a : Customize.Adding.values()) {
      add.add(
          k.button(a.label, new Customize.Add(a), Kit.Variant.GHOST, Kit.Size.XS)
              .key("add-" + a.name()));
    }
    out.add(
        ui.row(
                scope.key("scope"),
                ui.spacer().key("gap"),
                k.button(
                        "Import again",
                        new Customize.ImportAgain(),
                        Kit.Variant.SECONDARY,
                        Kit.Size.XS)
                    .key("import"),
                k.button("Reload", new Customize.Read(), Kit.Variant.GHOST, Kit.Size.XS)
                    .key("reload"))
            .gap(t.space(2))
            .align(Align.CENTER));
    out.add(
        ui.row(
                k.text("Add", Type.XS).color(t.mutedForeground()).key("label"),
                ui.row(add).gap(t.space(1)).key("adds"))
            .gap(t.space(2))
            .align(Align.CENTER));
    out.add(
        k.input(o.drafts().getOrDefault(FILTER, ""), "Filter by name…", Filter::new, Kit.Size.SM)
            .onKey("escape", new Filter("")));
    out.add(
        k.text(
                project
                    ? "Switches here apply in "
                        + root.getFileName()
                        + " only, over the global ones; a dim"
                        + " switch follows the global one."
                    : "Switches here apply in every project, unless a project sets" + " its own.",
                Type.XS)
            .color(t.mutedForeground()));
    var snapshot = setup.snapshot();
    if (snapshot.inventory().isEmpty()) {
      out.add(k.text("Reading what the agents may use…", Type.SM).color(t.mutedForeground()));
      return out;
    }
    for (var kind : Item.Kind.values()) {
      var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
      int found = 0;
      var seen = new HashSet<Item>();
      for (var e : snapshot.inventory()) {
        if (e.item().kind() != kind
            || !seen.add(e.item())
            || !project && e.origin() == Origin.PROJECT
            || !filter.isEmpty() && !e.item().name().toLowerCase(Locale.ROOT).contains(filter)) {
          continue;
        }
        if (found++ < SHOWN) {
          rows.add(row(k, setup, e, project, root, signIns).key(e.item().key()));
        }
      }
      if (found == 0) {
        continue;
      }
      var heading =
          ui.row(
                  k.text(kind.title() + " (" + found + ")", Type.XS)
                      .fontWeight(FontWeight.SEMI_BOLD)
                      .color(t.mutedForeground())
                      .grow(1)
                      .key("title"),
                  column(k, Target.LOTUS).key("l"),
                  column(k, Target.CLAUDE_CODE).key("c"),
                  column(k, Target.CODEX).key("x"),
                  ui.row().width(WIDE).key("end"))
              .align(Align.CENTER)
              .padding(Insets.of(t.space(4), 0, t.space(1), 0));
      out.add(heading);
      out.add(ui.column(rows).gap(0));
      if (found > SHOWN) {
        out.add(
            k.text("And " + (found - SHOWN) + " more: type in the filter to find one.", Type.XS)
                .color(t.mutedForeground()));
      }
    }
    for (int i = 0; i < Math.min(3, snapshot.problems().size()); i++) {
      out.add(
          ui.row(
                  k.icon(Icons.WARNING, 13).color(t.warning()),
                  k.text(snapshot.problems().get(i), Type.XS).color(t.mutedForeground()).grow(1))
              .gap(t.space(2))
              .align(Align.START));
    }
    return out;
  }

  /** The width of a target's column, and of the row's last. */
  private static final float COLUMN = 86, WIDE = 64;

  private static Node.Box<Pad.Msg> column(Kit<Pad.Msg> k, Target target) {
    return k.ui()
        .row(k.text(target.title(), Type.XS).color(k.theme().mutedForeground()).noWrap())
        .width(COLUMN)
        .align(Align.CENTER);
  }

  /** Where {@code e} came from, as the row says it. */
  static String from(Effective.Entry e) {
    return e.inPlugin() ? "In " + e.plugin() : e.origin().title();
  }

  /**
   * Where Claude Code's MCP sign-ins stand in {@code root} (ADR 0104): a Sign in button for each
   * server that waits for one, a line when none waits, and a check, which asks a Claude Code of its
   * own, before it has run there.
   */
  static Node.Box<Pad.Msg> claude(Kit<Pad.Msg> k, Path root, McpSignIns signIns) {
    var ui = k.ui();
    var t = k.theme();
    if (signIns.checking().contains(root)) {
      return ui.row(
              k.spinner(12, t.mutedForeground()).key("spin"),
              k.text("Asking Claude Code how its MCP servers stand…", Type.XS)
                  .color(t.mutedForeground())
                  .key("said"))
          .gap(t.space(2))
          .align(Align.CENTER);
    }
    var check =
        k.button(
                signIns.knows(root) ? "Check again" : "Check sign-ins",
                new McpSignIns.Check(root),
                Kit.Variant.GHOST,
                Kit.Size.XS)
            .key("check");
    var waiting = signIns.waiting(root);
    if (waiting.isEmpty()) {
      return ui.row(
              k.text(
                      signIns.knows(root)
                          ? "Claude Code needs no sign-in for its MCP servers here."
                          : "Claude Code has not said yet which of its MCP servers want a sign-in"
                              + " here.",
                      Type.XS)
                  .color(t.mutedForeground())
                  .grow(1)
                  .key("said"),
              check)
          .gap(t.space(2))
          .align(Align.CENTER);
    }
    var buttons =
        ui.each(
            waiting.subList(0, Math.min(SHOWN, waiting.size())),
            McpStatus::server,
            w -> signInButton(k, root, w.server(), signIns));
    return ui.column(
            ui.row(
                    k.icon(Icons.LOCK, 13).color(t.warning()).key("icon"),
                    k.text(
                            (waiting.size() == 1
                                    ? "One of Claude Code's MCP servers waits"
                                    : waiting.size() + " of Claude Code's MCP servers wait")
                                + " for you to sign in. Sign in opens the page in your browser;"
                                + " Claude Code keeps the sign-in.",
                            Type.XS)
                        .color(t.mutedForeground())
                        .grow(1)
                        .key("said"),
                    check)
                .gap(t.space(2))
                .align(Align.CENTER)
                .key("head"),
            ui.row(buttons).gap(t.space(1)).wraps().key("servers"))
        .gap(t.space(1.5f));
  }

  /** The button that signs in to Claude Code's {@code server}, or a line while it does. */
  private static Node<Pad.Msg> signInButton(
      Kit<Pad.Msg> k, Path root, String server, McpSignIns signIns) {
    var ui = k.ui();
    var t = k.theme();
    if (signIns.busy().contains(server)) {
      return ui.row(
              k.spinner(11, t.mutedForeground()),
              k.text("Signing in to " + McpSignIns.shown(server) + "…", Type.XS)
                  .color(t.mutedForeground()))
          .gap(t.space(1))
          .align(Align.CENTER);
    }
    return k.button(
        "Sign in to " + McpSignIns.shown(server),
        new McpSignIns.SignIn(root, server),
        Kit.Variant.SECONDARY,
        Kit.Size.XS);
  }

  private static Node.Box<Pad.Msg> row(
      Kit<Pad.Msg> k,
      AgentSetup setup,
      Effective.Entry e,
      boolean project,
      Path root,
      McpSignIns signIns) {
    var ui = k.ui();
    var t = k.theme();
    var snapshot = setup.snapshot();
    var layers = project ? snapshot.layers() : snapshot.globalLayers();
    var switches = new ArrayList<Node.Keyed<Pad.Msg>>();
    boolean overridden = false;
    for (var target : Target.values()) {
      boolean on = Effective.on(e, layers, target);
      boolean own =
          project
              ? snapshot.project().get(e.item(), target).isPresent()
              : snapshot.globalLayers().get(e.item(), target).isPresent();
      overridden |= project && own;
      boolean none = target == Target.CODEX && e.item().kind() == Item.Kind.COMMAND;
      Node<Pad.Msg> control =
          none
              ? k.text("—", Type.XS).color(t.mutedForeground())
              : k.toggle(
                      on,
                      new Flip(e.item(), target, !on, project),
                      target.title() + ": " + e.item().name())
                  .opacity(project && !own ? 0.55f : 1f);
      switches.add(ui.row(control).width(COLUMN).align(Align.CENTER).key(target.name()));
    }
    var end =
        overridden
            ? k.button("Inherit", new Inherit(e.item()), Kit.Variant.GHOST, Kit.Size.XS)
            : removable(setup, e)
                .map(r ->
                    k.iconButton(
                        Icons.TRASH,
                        new Customize.Ask(r),
                        Kit.Size.XS,
                        "Remove " + e.item().name()))
                .orElseGet(() -> ui.row());
    var waiting =
        e.item().kind() == Item.Kind.MCP
            ? McpSignIns.of(signIns.known().getOrDefault(root, List.of()), e)
                .filter(McpStatus::needsSignIn)
            : Optional.<McpStatus>empty();
    boolean waits = waiting.isPresent();
    var name =
        ui.row(
                k.text(e.item().name(), Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .noWrap()
                    .key("name"),
                k.badge(
                        from(e),
                        e.origin() == Origin.LOTUS ? Kit.Variant.SECONDARY : Kit.Variant.OUTLINE)
                    .key("from"),
                waits
                    ? signInButton(k, root, waiting.get().server(), signIns).key("sign-in")
                    : ui.row().key("sign-in"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .grow(1)
            .width(0)
            .clip();
    var line =
        ui.row(
                name.key("left"),
                ui.row(switches).key("switches"),
                ui.row(end).width(WIDE).align(Align.END).key("end"))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), 0));
    return ui.column(line.key("line"), k.separator().key("rule"));
  }

  /**
   * What removing {@code e} takes, as the Customize section's menu names it, when it can be
   * removed.
   */
  static Optional<Customize.Row> removable(AgentSetup setup, Effective.Entry e) {
    if (e.inPlugin()) {
      return Optional.empty();
    }
    var whose =
        switch (e.origin()) {
          case PROJECT -> AgentSetup.Whose.PROJECT;
          case LOCAL -> AgentSetup.Whose.LOCAL;
          case LOTUS, CLAUDE_CODE, CODEX, PLUGIN -> AgentSetup.Whose.USER;
        };
    Optional<Customize.Row> row =
        switch (e.item().kind()) {
          case PLUGIN ->
              setup.plugins().stream()
                  .filter(p -> p.id().equals(e.item().name()))
                  .findFirst()
                  .map(p -> new Customize.Row.PluginRow(p.id(), p.name(), p.enabled()));
          case MCP ->
              whose != AgentSetup.Whose.PLUGIN
                  ? Optional.of(new Customize.Row.ServerRow(e.item().name(), whose))
                  : Optional.empty();
          case SKILL, COMMAND, AGENT ->
              e.payload() instanceof Effective.Payload.File(var file)
                  ? Optional.of(
                      new Customize.Row.PartRow(
                          part(e.item().kind()), e.item().name(), file, whose))
                  : e.payload() instanceof Effective.Payload.Folder(var folder)
                      ? Optional.of(
                          new Customize.Row.PartRow(
                              part(e.item().kind()),
                              e.item().name(),
                              folder.resolve("SKILL.md"),
                              whose))
                      : Optional.empty();
        };
    return row.filter(Customize::removable);
  }

  private static NewParts.Kind part(Item.Kind kind) {
    return switch (kind) {
      case SKILL -> NewParts.Kind.SKILL;
      case COMMAND -> NewParts.Kind.COMMAND;
      case AGENT, MCP, PLUGIN -> NewParts.Kind.AGENT;
    };
  }
}
