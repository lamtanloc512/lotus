package lotus.studio.ui.bots;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.scope.AgentSettings;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Efforts;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.Crew;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.ui.agent.AgentView;

/**
 * The dialog that makes or edits a bot (ADR 0076): its name, what it is for, the instructions given
 * with each task, selects for provider, model, effort and mode, and whether each session it runs
 * works in a worktree of its own; Add or Save keeps it, Delete asks first, Escape, Cancel or a
 * press beside it shuts it. Pure view.
 */
public final class BotDialog {

  private BotDialog() {}

  private static final List<Session.Mode> MODES =
      List.of(Session.Mode.ASK, Session.Mode.ACCEPT_EDITS, Session.Mode.AUTO, Session.Mode.PLAN);

  /** The dialog while a bot is edited, and nothing else. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.crew().editing().map(d -> dialog(d, k));
  }

  /** The choices of select {@code field}, the one the bot has checked; none with no dialog. */
  public static List<MenuEntry<Message>> choices(Studio s, ContextMenu.BotChoice.Field field) {
    var draft = s.crew().editing();
    if (draft.isEmpty()) {
      return List.of();
    }
    var b = draft.get().bot();
    var out = new ArrayList<MenuEntry<Message>>();
    switch (field) {
      case PROVIDER -> {
        var inUse = Model.of(s.inUse());
        for (var p : AgentSettings.Provider.values()) {
          var address = p == inUse.provider() ? inUse.baseUrl() : "";
          var effort =
              Efforts.supported(p).contains(b.effort()) ? b.effort() : AgentSettings.Effort.MEDIUM;
          out.add(
              item(Access.name(p), b.on(p, address, "").effort(effort)).checked(p == b.provider()));
        }
      }
      case MODEL -> {
        var models = new LinkedHashSet<String>();
        models.add("");
        models.addAll(Access.suggested(b.provider()));
        var inUse = Model.of(s.inUse());
        if (inUse.provider() == b.provider() && !inUse.model().isBlank()) {
          models.add(inUse.model());
        }
        if (!b.model().isBlank()) {
          models.add(b.model());
        }
        for (var m : models) {
          var row = item(m.isBlank() ? "Default" : m, b.on(b.provider(), b.address(), m));
          out.add((m.isBlank() ? row.detail("the provider's") : row).checked(m.equals(b.model())));
        }
      }
      case EFFORT -> {
        for (var e : Efforts.supported(b.provider())) {
          out.add(item(AgentView.effortLabel(e), b.effort(e)).checked(e == b.effort()));
        }
      }
      case MODE -> {
        for (var m : MODES) {
          out.add(
              item(AgentView.modeName(m), b.mode(m))
                  .icon(AgentView.modeIcon(m))
                  .detail(Bots.mode(m))
                  .checked(m == b.mode()));
        }
      }
    }
    return out;
  }

  private static MenuEntry.Item<Message> item(String label, Bots.Bot changed) {
    return MenuEntry.item(label, (Message) new MenuMessage.Pick(new BotsMessage.Edit(changed)));
  }

  private static Node<Message> dialog(Crew.Draft d, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var b = d.bot();
    var proposal = d.proposal();
    boolean deleting = proposal.filter(Crew.Proposal::delete).isPresent();
    Message cancel = new BotsMessage.Discard();
    Message save = new BotsMessage.Save();
    var close =
        k.quiet(ui.row(k.icon(Icons.X, 16)).padding(t.space(1)).radius(t.radius()))
            .onPress(cancel)
            .label("Close");
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        ui.row(
                k.icon(Icons.BOT, 16).color(t.mutedForeground()),
                k.text(deleting ? "Delete Bot?" : d.isNew() ? "New Bot" : "Edit Bot", Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground()),
                ui.row().grow(1),
                close)
            .gap(t.space(2))
            .align(Align.CENTER)
            .key("title"));
    parts.add(
        proposal
            .<Node.Keyed<Message>>map(p ->
                ui.row(
                        k.icon(Icons.SPARKLES, 14).color(t.mutedForeground()),
                        k.text(
                                p.delete()
                                    ? "The agent in “"
                                        + p.by()
                                        + "” proposes to delete this bot. Sessions it ran stay;"
                                        + " it starts no more. The agent is told what you choose."
                                    : "The agent in “"
                                        + p.by()
                                        + "” proposes this bot. Save it as it is, change it first,"
                                        + " or cancel; the agent is told what you do.",
                                Type.SM)
                            .color(t.foreground())
                            .grow(1)
                            .width(0))
                    .gap(t.space(2))
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .radius(t.radiusMd())
                    .background(t.muted())
                    .key("about"))
            .orElseGet(() ->
                k.text(
                        "A bot is a way to run a session that an agent can start sessions with: a"
                            + " model chosen for the job, and what it is told with each task.",
                        Type.SM)
                    .color(t.mutedForeground())
                    .key("about")));
    parts.add(
        field(
                k,
                "Name",
                k.input(
                    b.name(),
                    "reviewer",
                    x -> (Message) new BotsMessage.Edit(b.named(x)),
                    true,
                    Kit.Size.SM,
                    "Name"))
            .key("name"));
    parts.add(
        field(
                k,
                "What it is for",
                k.input(
                    b.role(),
                    "Reads a diff and points out mistakes",
                    x -> (Message) new BotsMessage.Edit(b.role(x)),
                    false,
                    Kit.Size.SM,
                    "What it is for"))
            .key("role"));
    float size = t.size(Type.SM);
    int lines = Math.clamp(b.instructions().split("\n", -1).length, 3, 10);
    var instructions =
        ui.editor(b.instructions(), x -> (Message) new BotsMessage.Edit(b.instructions(x)))
            .lineNumbers(false)
            .style(
                Style.empty()
                    .fontSize(size)
                    .lineHeight(1.5f)
                    .color(t.foreground())
                    .height(lines * size * 1.5f + 2))
            .key("instructions-editor");
    parts.add(
        field(
                k,
                "Instructions, given with each task",
                ui.column(instructions)
                    .padding(Insets.symmetric(t.space(1.5f), t.space(2)))
                    .radius(t.radiusMd())
                    .border(1, t.border())
                    .background(t.fieldBackground()))
            .key("instructions"));
    parts.add(
        ui.row(
                field(
                        k,
                        "Provider",
                        select(k, Access.name(b.provider()), ContextMenu.BotChoice.Field.PROVIDER))
                    .width(0)
                    .grow(1),
                field(
                        k,
                        "Model",
                        select(
                            k,
                            b.model().isBlank() ? "Default" : b.model(),
                            ContextMenu.BotChoice.Field.MODEL))
                    .width(0)
                    .grow(1))
            .gap(t.space(3))
            .key("where"));
    parts.add(
        ui.row(
                field(
                        k,
                        "Effort",
                        select(
                            k,
                            AgentView.effortLabel(b.effort()),
                            ContextMenu.BotChoice.Field.EFFORT))
                    .width(0)
                    .grow(1),
                field(
                        k,
                        "Mode",
                        select(k, AgentView.modeName(b.mode()), ContextMenu.BotChoice.Field.MODE))
                    .width(0)
                    .grow(1))
            .gap(t.space(3))
            .key("how"));
    parts.add(
        ui.row(
                k.toggle(
                    b.worktree(),
                    (Message) new BotsMessage.Edit(b.worktree(!b.worktree())),
                    "Its own worktree"),
                ui.column(
                        k.text("Its own worktree", Type.SM).color(t.foreground()),
                        k.text(
                                "Each session it runs works on a branch of its own, beside the"
                                    + " folder.",
                                Type.XS)
                            .color(t.mutedForeground()))
                    .grow(1)
                    .width(0))
            .gap(t.space(3))
            .align(Align.CENTER)
            .key("worktree"));
    var delete =
        d.isNew() || deleting
            ? ui.row()
            : k.button(
                "Delete",
                (Message)
                    new PanelMessage.Ask(
                        new Panel.Alert(
                            "Delete the bot " + b.name() + "?",
                            "Sessions it ran stay; it starts no more.",
                            "Delete",
                            new BotsMessage.Delete(b.id()))),
                Kit.Variant.DESTRUCTIVE,
                Kit.Size.SM);
    parts.add(
        (deleting
                ? ui.row(
                    ui.row().grow(1),
                    k.button("Keep", cancel, Kit.Variant.GHOST, Kit.Size.SM),
                    k.button(
                        "Delete",
                        (Message) new BotsMessage.Delete(b.id()),
                        Kit.Variant.DESTRUCTIVE,
                        Kit.Size.SM))
                : ui.row(
                    delete,
                    ui.row().grow(1),
                    k.button("Cancel", cancel, Kit.Variant.GHOST, Kit.Size.SM),
                    k.button(
                        d.isNew() ? "Add" : "Save",
                        save,
                        b.name().isBlank() ? Kit.Variant.SECONDARY : Kit.Variant.PRIMARY,
                        Kit.Size.SM)))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(1), 0, 0, 0))
            .key("buttons"));
    var panel =
        ui.column(parts)
            .gap(t.space(4))
            .padding(t.space(5))
            .width(t.space(132))
            .shrinkTo(0)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .onKey("escape", cancel)
            .onKey("mod-enter", save);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(cancel);
    return k.modal(scrim, panel);
  }

  /** A select: what is chosen and a chevron; a press opens {@code field}'s choices under it. */
  private static Node.Box<Message> select(
      Kit<Message> k, String shown, ContextMenu.BotChoice.Field field) {
    var t = k.theme();
    return k.item(
            Kit.Size.SM,
            false,
            List.of(
                k.text(shown, Type.SM).color(t.foreground()).maxLines(1).grow(1).giveUp(1),
                k.icon(Icons.CHEVRON_DOWN, 12).color(t.mutedForeground())))
        .border(1, t.border())
        .radius(t.radiusMd())
        .onPressAt(at -> new MenuMessage.Show(new ContextMenu.BotChoice(field), at))
        .label(field.name().charAt(0) + field.name().substring(1).toLowerCase());
  }

  private static Node.Box<Message> field(Kit<Message> k, String label, Node<Message> control) {
    var t = k.theme();
    return k.ui()
        .column(
            k.text(label, Type.XS).fontWeight(FontWeight.MEDIUM).color(t.mutedForeground()),
            control)
        .gap(t.space(1.5f));
  }
}
