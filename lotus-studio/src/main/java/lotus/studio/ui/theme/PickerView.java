package lotus.studio.ui.theme;

import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Colors;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Look;
import lotus.kit.Motion;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.ui.common.Picking;

/** Select Color Theme drawn over the window while it is open. Pure view. */
public final class PickerView {

  private PickerView() {}

  /** How wide the card is. */
  static final float WIDTH = 520;

  /** The layer over the window, while the picker is open. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    if (s.picker().isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var p = s.picker().get();
    var rows = p.rows();
    var field =
        Picking.<Message>field(
            k,
            p.typed(),
            "Select a colour theme…",
            ThemeMessage.Typed::new,
            Map.of(
                "up", new ThemeMessage.Move(-1),
                "down", new ThemeMessage.Move(1),
                "enter", new ThemeMessage.Confirm(),
                "escape", new ThemeMessage.Close()),
            "theme-picker-text");
    var auto = Look.modern(s.systemDark());
    Node<Message> body =
        rows.isEmpty()
            ? k.muted("No theme matches")
            : Picking.list(
                k,
                rows.size(),
                p.selected(),
                (i, chosen) -> {
                  var item = rows.get(i);
                  return row(
                      k,
                      item.look().orElse(auto),
                      item.name(),
                      item.about(),
                      chosen,
                      new ThemeMessage.Pick(item.choice()));
                });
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
    var scrim = ui.row().onPress((Message) new ThemeMessage.Close()).role(Role.NONE);
    return Optional.of(
        ui.stack(scrim, placed).access(Access.of(Role.DIALOG).label("Select color theme")));
  }

  /** One theme: a preview of its page, text and primary colour, its name, a line about it. */
  static Node.Box<Message> row(
      Kit<Message> k, Look look, String name, String about, boolean chosen, Message onPress) {
    var ui = k.ui();
    var t = k.theme();
    var p = look.theme();
    var preview =
        ui.row(
                ui.row().size(t.space(2), t.space(2)).radius(t.space(1)).background(p.primary()),
                ui.column(
                        ui.row()
                            .size(t.space(4), t.space(0.75f))
                            .radius(t.space(0.5f))
                            .background(p.foreground()),
                        ui.row()
                            .size(t.space(3), t.space(0.75f))
                            .radius(t.space(0.5f))
                            .background(p.mutedForeground()))
                    .gap(t.space(0.75f)))
            .gap(t.space(1))
            .align(Align.CENTER)
            .size(t.space(10), t.space(6.5f))
            .padding(Insets.symmetric(0, t.space(1.5f)))
            .radius(t.radiusSm())
            .background(p.background())
            .border(1, Colors.mix(p.background(), p.foreground(), 0.25));
    var parts = new ArrayList<Node<Message>>();
    parts.add(preview);
    parts.add(
        k.text(name, Type.SM)
            .fontWeight(chosen ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(t.foreground())
            .noWrap());
    parts.add(
        about.isEmpty()
            ? ui.spacer()
            : k.text(about, Type.XS).color(t.mutedForeground()).keepEnd().grow(1));
    if (chosen) {
      parts.add(
          ui.icon(Icons.CHECK).size(k.metrics(Kit.Size.DEFAULT).icon()).color(t.foreground()));
    }
    return k.item(Kit.Size.LG, chosen, parts).onPress(onPress);
  }
}
