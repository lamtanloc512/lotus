package lotus.studio.ui.setup;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.setup.Effective;
import lotus.agent.setup.Item;
import lotus.agent.setup.Origin;
import lotus.agent.setup.Target;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.setup.Setup;
import lotus.studio.domain.setup.SetupMessage;

/**
 * Settings › Skills &amp; MCP (ADR 0082): every MCP server, plugin, skill, command and subagent the
 * setup store holds, where each came from, and a switch per target (Studio's own agent, Claude
 * Code, Codex) for every project or for this one, with adding, editing and removing MCP servers.
 * The rows come from the setup page's own state, read off the UI thread; a switch writes the layer
 * and reads it again. A group lists at most {@value #SHOWN} rows; the filter finds the rest. Pure
 * view.
 */
public final class SetupPage {

  private SetupPage() {}

  /** The most rows a group shows. */
  static final int SHOWN = 60;

  /** The width of a target's column, and of the row's end. */
  static final float COLUMN = 86, WIDE = 64;

  /** The section's rows. */
  public static List<Node<Message>> section(Studio s, Kit<Message> k) {
    var u = s.setup();
    var out = new ArrayList<Node<Message>>();
    out.add(
        k.text(
                "Studio keeps the MCP servers, plugins, skills, commands and subagents every agent"
                    + " may use. Claude Code and Codex get only what is switched on for them here,"
                    + " and what they had was imported. Your claude.ai connectors (Gmail, Drive and"
                    + " the like) live in your Claude account: they cannot be copied, and Claude"
                    + " Code does not load them here.",
                Type.XS)
            .color(k.theme().mutedForeground()));
    out.add(controls(s, u, k));
    out.add(
        k.input(u.filter(), "Filter by name…", SetupMessage.Filter::new, Kit.Size.SM)
            .onKey("escape", (Message) new SetupMessage.Filter("")));
    out.add(
        k.text(
                u.scope() == Setup.Scope.PROJECT
                    ? "Switches here apply in "
                        + s.folder()
                            .root()
                            .map(p -> p.getFileName().toString())
                            .orElse("this folder")
                        + " only, over the global ones; a dim switch follows the global one."
                    : "Switches here apply in every project, unless a project sets its own.",
                Type.XS)
            .color(k.theme().mutedForeground()));
    if (u.reading() && u.snapshot().inventory().isEmpty()) {
      out.add(
          k.text("Reading what the agents may use…", Type.SM).color(k.theme().mutedForeground()));
      return out;
    }
    if (!u.error().isEmpty()) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.WARNING, 13).color(k.theme().destructive()),
                  k.text(u.error(), Type.XS).color(k.theme().destructive()).grow(1))
              .gap(k.theme().space(2))
              .align(Align.START));
    }
    var rows = u.rows();
    if (rows.isEmpty()) {
      out.add(
          k.text(
                  u.filter().isBlank()
                      ? "Nothing here yet. Add an MCP server, or import what Claude Code and Codex"
                          + " have."
                      : "No name holds “" + u.filter().strip() + "”.",
                  Type.SM)
              .color(k.theme().mutedForeground()));
      return out;
    }
    for (var kind : Item.Kind.values()) {
      var of = rows.stream().filter(e -> e.item().kind() == kind).toList();
      if (of.isEmpty()) {
        continue;
      }
      out.add(heading(kind, of.size(), k));
      var lines = new ArrayList<Node.Keyed<Message>>();
      for (var e : of.subList(0, Math.min(SHOWN, of.size()))) {
        lines.add(row(u, e, k).key(e.item().key()));
      }
      out.add(k.ui().column(lines));
      if (of.size() > SHOWN) {
        out.add(
            k.text("And " + (of.size() - SHOWN) + " more: type in the filter to find one.", Type.XS)
                .color(k.theme().mutedForeground()));
      }
    }
    for (int i = 0; i < Math.min(3, u.snapshot().problems().size()); i++) {
      out.add(
          k.ui()
              .row(
                  k.icon(Icons.WARNING, 13).color(k.theme().warning()),
                  k.text(u.snapshot().problems().get(i), Type.XS)
                      .color(k.theme().mutedForeground()))
              .gap(k.theme().space(2))
              .align(Align.START));
    }
    return out;
  }

  /** The scope switch, Reload and Add, in one row. */
  private static Node<Message> controls(Studio s, Setup u, Kit<Message> k) {
    var ui = k.ui();
    boolean folder = s.folder().root().isPresent();
    var scope =
        k.segmented(
            k.segment(
                "Global", u.scope() == Setup.Scope.GLOBAL, new SetupMessage.ScopePicked(false)),
            k.segment(
                "This project",
                u.scope() == Setup.Scope.PROJECT,
                new SetupMessage.ScopePicked(true)));
    var buttons = new ArrayList<Node.Keyed<Message>>();
    buttons.add(
        k.button(
                "Add MCP server",
                (Message) new SetupMessage.Add(),
                Kit.Variant.SECONDARY,
                Kit.Size.SM)
            .key("add"));
    buttons.add(
        k.button("Reload", (Message) new SetupMessage.Reload(), Kit.Variant.GHOST, Kit.Size.SM)
            .key("reload"));
    return ui.row(
            scope.key("scope"),
            folder
                ? ui.spacer().key("gap")
                : k.text("Open a folder to switch this project's own.", Type.XS)
                    .color(k.theme().mutedForeground())
                    .key("note"),
            ui.row(buttons).gap(k.theme().space(1)).key("buttons"))
        .gap(k.theme().space(2))
        .align(Align.CENTER);
  }

  /** A group's heading: its name and count, then a column per target. */
  private static Node<Message> heading(Item.Kind kind, int count, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        ui.row(
                k.text(kind.title() + " (" + count + ")", Type.XS)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.mutedForeground()))
            .grow(1)
            .width(0)
            .clip()
            .key("title"));
    for (var target : Target.values()) {
      parts.add(
          ui.row(k.text(Setup.title(target), Type.XS).color(t.mutedForeground()).noWrap())
              .width(COLUMN)
              .align(Align.CENTER)
              .key(target.name()));
    }
    parts.add(ui.row().width(WIDE).key("end"));
    return ui.row(parts)
        .gap(0)
        .align(Align.CENTER)
        .padding(Insets.of(t.space(4), 0, t.space(1), 0));
  }

  /** One item: its name, where it came from, a switch per target, and what may be done to it. */
  private static Node<Message> row(Setup u, Effective.Entry e, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var switches = new ArrayList<Node.Keyed<Message>>();
    for (var target : Target.values()) {
      boolean on = u.on(e, target);
      boolean own = u.own(e.item(), target);
      boolean none = !Setup.offered(e.item().kind(), target);
      Node<Message> control =
          none
              ? k.text("—", Type.XS).color(t.mutedForeground())
              : k.toggle(on, new SetupMessage.Toggle(e.item(), target, !on), Setup.title(target))
                  .opacity(u.scope() == Setup.Scope.PROJECT && !own ? 0.55f : 1f);
      switches.add(ui.row(control).width(COLUMN).align(Align.CENTER).key(target.name()));
    }
    var end = new ArrayList<Node.Keyed<Message>>();
    if (u.scope() == Setup.Scope.PROJECT && u.own(e.item(), Target.LOTUS)) {
      end.add(
          k.button(
                  "Inherit",
                  (Message) new SetupMessage.Inherit(e.item()),
                  Kit.Variant.GHOST,
                  Kit.Size.XS)
              .key("inherit"));
    }
    boolean writable = e.item().kind() == Item.Kind.MCP && Setup.writable(e).isPresent();
    if (writable) {
      end.add(
          k.iconButton(
                  Icons.PENCIL,
                  (Message) new SetupMessage.Edit(e.item().name()),
                  Kit.Size.XS,
                  "Edit " + e.item().name())
              .key("edit"));
      end.add(
          k.iconButton(
                  Icons.TRASH,
                  (Message) new SetupMessage.AskRemove(e.item().name()),
                  Kit.Size.XS,
                  "Remove " + e.item().name())
              .key("remove"));
    }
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
                    .key("from"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .grow(1)
            .width(0)
            .clip();
    var line =
        ui.row(
                name.key("left"),
                ui.row(switches).gap(0).key("switches"),
                ui.row(end).width(WIDE).align(Align.END).key("end"))
            .gap(0)
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1.5f), 0));
    return ui.column(line.key("line"), k.separator().key("rule"));
  }

  /** Where {@code e} came from, as the row says it. */
  static String from(Effective.Entry e) {
    return e.inPlugin() ? "In " + e.plugin() : Setup.title(e.origin());
  }
}
