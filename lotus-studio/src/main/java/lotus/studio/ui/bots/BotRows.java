package lotus.studio.ui.bots;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Efforts;
import lotus.studio.domain.ai.Access;
import lotus.studio.domain.bots.Bots;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.ui.agent.AgentView;

/**
 * The overview's Bots section (ADR 0076): each bot on a card with a switch that turns it off for
 * the shown session, what it is for, and its model and effort there, which a select changes for
 * that session alone; ↶ gives it its own again. Pure view.
 */
public final class BotRows {

  private BotRows() {}

  /** What the section's head says: how many bots the session may use, of all. */
  public static String count(Bots.State b, String session) {
    int on = b.usable(session).size();
    return on == b.bots().size() ? String.valueOf(on) : on + " of " + b.bots().size();
  }

  /** The cards of the bots as session {@code session} has them. */
  public static Node<Message> rows(Bots.State b, String session, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (var bot : b.bots()) {
      var o = b.override(session, bot.id());
      var here = o.applied(bot);
      var name =
          k.text(bot.name(), Type.SM)
              .color(o.off() ? t.mutedForeground() : t.foreground())
              .maxLines(1)
              .grow(1)
              .giveUp(1);
      var reset =
          o.model().isPresent() || o.effort().isPresent()
              ? k.iconButton(
                  Icons.UNDO,
                  (Message)
                      new BotsMessage.Change(session, bot.id(), Bots.Override.NONE.off(o.off())),
                  Kit.Size.XS,
                  "Its own model and effort")
              : ui.row();
      var role =
          bot.role().isBlank()
              ? ui.row()
              : k.text(bot.role(), Type.XS).color(t.mutedForeground()).maxLines(2);
      var selects =
          o.off()
              ? ui.row()
              : ui.row(
                      select(
                              k,
                              here.model().isBlank() ? Access.name(bot.provider()) : here.model(),
                              new ContextMenu.BotHere(
                                  session, bot.id(), ContextMenu.BotChoice.Field.MODEL))
                          .width(0)
                          .grow(2),
                      select(
                              k,
                              AgentView.effortLabel(here.effort()),
                              new ContextMenu.BotHere(
                                  session, bot.id(), ContextMenu.BotChoice.Field.EFFORT))
                          .width(0)
                          .grow(1))
                  .gap(t.space(2));
      rows.add(
          ui.column(
                  ui.row(
                          k.toggle(
                              !o.off(),
                              (Message) new BotsMessage.Toggle(session, bot.id()),
                              "Use " + bot.name() + " in this session"),
                          name,
                          reset)
                      .gap(t.space(2))
                      .align(Align.CENTER),
                  role,
                  selects)
              .gap(t.space(1.5f))
              .padding(Insets.all(t.space(2.5f)))
              .radius(t.radiusMd())
              .border(1, t.border())
              .background(t.card())
              .key("bot:" + bot.id()));
    }
    return ui.column(rows).gap(t.space(2));
  }

  /**
   * The choices of bot {@code id}'s model or effort for session {@code session} alone, the one it
   * runs on there checked; picking its own clears the change.
   */
  public static List<MenuEntry<Message>> choices(
      Studio s, String session, String id, ContextMenu.BotChoice.Field field) {
    var b = s.crew().state();
    var found = b.bot(id);
    if (found.isEmpty()) {
      return List.of();
    }
    var bot = found.get();
    var o = b.override(session, id);
    var here = o.applied(bot);
    var out = new ArrayList<MenuEntry<Message>>();
    switch (field) {
      case MODEL -> {
        var models = new LinkedHashSet<String>();
        models.add(bot.model());
        models.addAll(Access.suggested(bot.provider()));
        models.add(here.model());
        for (var m : models) {
          var change = o.model(m.equals(bot.model()) ? Optional.empty() : Optional.of(m));
          var row = item(m.isBlank() ? "Default" : m, session, id, change);
          out.add(
              (m.equals(bot.model()) ? row.detail("its own") : row)
                  .checked(m.equals(here.model())));
        }
      }
      case EFFORT -> {
        for (var e : Efforts.supported(bot.provider())) {
          var change = o.effort(e == bot.effort() ? Optional.empty() : Optional.of(e));
          var row = item(AgentView.effortLabel(e), session, id, change);
          out.add((e == bot.effort() ? row.detail("its own") : row).checked(e == here.effort()));
        }
      }
      case PROVIDER, MODE -> {}
    }
    return out;
  }

  private static MenuEntry.Item<Message> item(
      String label, String session, String bot, Bots.Override change) {
    return MenuEntry.item(
        label, (Message) new MenuMessage.Pick(new BotsMessage.Change(session, bot, change)));
  }

  private static Node.Box<Message> select(Kit<Message> k, String shown, ContextMenu.BotHere at) {
    var t = k.theme();
    return k.item(
            Kit.Size.XS,
            false,
            List.of(
                k.text(shown, Type.XS).color(t.foreground()).maxLines(1).grow(1).giveUp(1),
                k.icon(Icons.CHEVRON_DOWN, 11).color(t.mutedForeground())))
        .border(1, t.border())
        .radius(t.radiusMd())
        .onPressAt(p -> new MenuMessage.Show(at, p))
        .label(at.field() == ContextMenu.BotChoice.Field.MODEL ? "Model" : "Effort");
  }
}
