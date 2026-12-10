package lotus.studio.ui.commands;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.CommandsRules;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.ui.common.Picking;

/**
 * The command palette drawn over the window while it is open: a field and, under it, every command
 * that can run now, each with its category and its keys; and, while a key sequence waits, a small
 * card saying which strokes it has. Pure views.
 */
public final class PaletteView {

  private PaletteView() {}

  /** How wide the card is. */
  static final float WIDTH = 600;

  /** The layer over the window, while the palette is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var open = s.commands().palette();
    if (open.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var palette = open.get();
    var rows = CommandsRules.rows(s);
    var field =
        Picking.<Message>field(
            k,
            palette.typed(),
            "Type a command…",
            CommandsMessage.Typed::new,
            Map.of(
                "up", new CommandsMessage.Move(-1),
                "down", new CommandsMessage.Move(1),
                "enter", new CommandsMessage.Confirm(),
                "escape", new CommandsMessage.Close()),
            "palette-text");
    var recent = palette.typed().isBlank() ? s.commands().recent() : List.<Command.Id>of();
    Node<Message> body =
        rows.isEmpty()
            ? k.muted("No command matches")
            : Picking.list(
                k,
                rows.size(),
                palette.selected(),
                (i, chosen) -> row(s, k, rows.get(i), chosen, recent.contains(rows.get(i).id())));
    var card =
        ui.column(field, body)
            .gap(t.space(2))
            .width(WIDTH)
            .padding(Insets.all(t.space(2)))
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip()
            .passThrough(false)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var placed =
        ui.column(ui.row(card))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(16), 0, 0, 0))
            .passThrough(true);
    var scrim = ui.row().onPress((Message) new CommandsMessage.Close()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Command palette")));
  }

  /** The strokes of a waiting key sequence in a card at the window's bottom right, while one is. */
  public static Optional<Node<Message>> waiting(Studio s, Kit<Message> k) {
    return s.commands()
        .waitingLabel()
        .map(label -> {
          var ui = k.ui();
          var t = k.theme();
          return ui.column(ui.spacer(), ui.row(ui.spacer(), k.kbd(label)))
              .padding(Insets.all(t.space(3)))
              .passThrough(true);
        });
  }

  private static Node<Message> row(
      Studio s, Kit<Message> k, Command<Studio, Message> c, boolean chosen, boolean recent) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        ui.row(k.text(c.category(), Type.XS).color(t.mutedForeground()).maxLines(1))
            .width(t.space(14))
            .key("category"));
    parts.add(k.text(c.title(), Type.SM).color(t.foreground()).maxLines(1).grow(1).key("title"));
    if (recent) {
      parts.add(
          k.text("recently used", Type.XS).color(t.mutedForeground()).maxLines(1).key("recent"));
    }
    StudioCommands.label(s.commands().keymap(), c.id(), s.commands().platform())
        .ifPresent(label -> parts.add(k.kbd(label).key("keys")));
    return k.item(Kit.Size.DEFAULT, chosen, new ArrayList<Node<Message>>(parts))
        .onPress(new CommandsMessage.Pick(c.id()));
  }
}
