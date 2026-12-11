package lotus.studio.ui.settings;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;

/**
 * The Settings page's own controls: an action is a small button with a hairline edge on the page's
 * colour, an icon before its label when one says what it does; a card holds a group's rows, a thin
 * line between each. Pure views.
 */
public final class Actions {

  private Actions() {}

  /** An action labelled {@code label} that sends {@code onPress}. */
  public static Node.Box<Message> button(Kit<Message> k, String label, Message onPress) {
    return box(k, null, label, onPress);
  }

  /** An action with {@code icon} before {@code label}. */
  public static Node.Box<Message> button(Kit<Message> k, Icon icon, String label, Message onPress) {
    return box(k, icon, label, onPress);
  }

  private static Node.Box<Message> box(Kit<Message> k, Icon icon, String label, Message onPress) {
    var t = k.theme();
    var m = k.metrics(Kit.Size.SM);
    var parts = new ArrayList<Node.Keyed<Message>>();
    if (icon != null) {
      parts.add(k.ui().icon(icon).size(13).color(t.foreground()).key("icon"));
    }
    parts.add(
        k.text(label, Type.XS)
            .fontWeight(FontWeight.MEDIUM)
            .color(t.foreground())
            .noWrap()
            .key("label"));
    return k.ui()
        .row(parts)
        .gap(t.space(1.5f))
        .align(Align.CENTER)
        .height(m.height() - t.space(0.5f))
        .padding(Insets.symmetric(0, t.space(2.5f)))
        .radius(m.radius())
        .border(1, t.border())
        .background(t.background())
        .hover(Style.empty().background(k.hover()))
        .active(Style.empty().background(k.pressed()))
        .transition(Kit.COLORS)
        .onPress(onPress)
        .label(label);
  }

  /** A group's heading: its name over its card; none for {@code ""}. */
  public static Node<Message> heading(Kit<Message> k, String title, boolean first) {
    var t = k.theme();
    return k.ui()
        .column(k.text(title, Type.SM).fontWeight(FontWeight.SEMI_BOLD).color(t.foreground()))
        .padding(Insets.of(first ? t.space(1) : t.space(6), 0, t.space(2), t.space(0.5f)));
  }

  /** {@code rows} in a rounded, edged card, a thin line between each two. */
  public static Node<Message> card(Kit<Message> k, List<Node<Message>> rows) {
    var t = k.theme();
    var items = new ArrayList<Node.Keyed<Message>>();
    for (int i = 0; i < rows.size(); i++) {
      if (i > 0) {
        items.add(k.separator().key("line-" + i));
      }
      items.add(rows.get(i).key(i));
    }
    return k.ui()
        .column(items)
        .padding(Insets.symmetric(0, t.space(4)))
        .radius(t.radiusLg())
        .border(1, t.border())
        .background(t.muted().withAlpha(t.darkMode() ? 0.35 : 0.45))
        .clip();
  }
}
