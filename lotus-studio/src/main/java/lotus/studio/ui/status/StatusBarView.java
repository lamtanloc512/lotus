package lotus.studio.ui.status;

import java.util.ArrayList;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.status.Status;

/**
 * The status bar: a hairline over one quiet row, the notice on the left and what the tab shown says
 * of itself on the right ({@link Status#facts}). When the window narrows the notice gives up its
 * width first, then the facts from the left. Pure view.
 */
public final class StatusBarView {

  private StatusBarView() {}

  /** The bar for {@code s}. */
  public static Node<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var row = new ArrayList<Node.Keyed<Message>>();
    ProblemsBar.items(s, k, row);
    var busy = ProblemsBar.activity(s);
    if (busy.isPresent()) {
      row.add(
          item(
                  k,
                  ui.row(
                          k.spinner(k.metrics(Kit.Size.XS).icon(), t.mutedForeground()),
                          k.text(busy.get(), Type.XS).color(t.mutedForeground()).maxLines(1))
                      .gap(t.space(1.5f))
                      .align(Align.CENTER))
              .giveUp(23)
              .clip()
              .key("activity"));
    } else if (!s.notice().isEmpty()) {
      row.add(
          item(k, k.text(s.notice(), Type.XS).color(t.foreground()).maxLines(1))
              .giveUp(20)
              .clip()
              .key("notice"));
    }
    row.add(ui.spacer().key("spacer"));
    var facts = Status.facts(s);
    for (int i = 0; i < facts.size(); i++) {
      var f = facts.get(i);
      var label = k.text(f.text(), Type.XS).color(t.mutedForeground()).noWrap();
      var box =
          f.press().map(press -> quiet(k, label).onPress(press)).orElseGet(() -> item(k, label));
      row.add(box.giveUp(facts.size() - i).clip().key(f.key()));
    }
    return ui.column(
        k.separator(),
        ui.row(row)
            .align(Align.CENTER)
            .height(t.space(7))
            .padding(Insets.symmetric(0, t.space(1)))
            .background(t.statusBar())
            .access(Access.of(Role.REGION).label("Status bar")));
  }

  static Node.Box<Message> item(Kit<Message> k, Node<Message> content) {
    return k.ui()
        .row(content)
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, k.theme().space(1.5f)));
  }

  static Node.Box<Message> quiet(Kit<Message> k, Node<Message> content) {
    var t = k.theme();
    return k.quiet(
        k.ui()
            .row(content)
            .align(Align.CENTER)
            .height(t.space(5))
            .radius(t.radiusSm())
            .padding(Insets.symmetric(0, t.space(1.5f))));
  }
}
