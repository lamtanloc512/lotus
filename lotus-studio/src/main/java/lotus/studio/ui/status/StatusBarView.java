package lotus.studio.ui.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.status.Status;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.window.WindowMessage;

/**
 * The status bar: a hairline over one quiet row. On the left the problems, the shown file's merge
 * conflicts ({@link ConflictsBar}), the notice and the language servers' item ({@link ServersBar});
 * on the right what the tab shown says of itself ({@link Status#facts}; none in the Agent view,
 * which shows no file), the caret drawn as a quiet button, then the toggles of the terminal panel
 * and the right panel. When the window narrows the items give up their width in the order of their
 * ranks, the highest first: what a server is doing, the message at the caret, the notice, the
 * file's own problems, the selection, the encoding, the line breaks, the indent, the language, the
 * toggles. The problem counts and the caret never leave. Pure view.
 */
public final class StatusBarView {

  private StatusBarView() {}

  /** The ranks: the highest gives up its width first. */
  static final int NOTICE = 12, RIGHT_TOGGLES = 3;

  private static final Map<String, Integer> RANKS =
      Map.of(
          "selection", 10,
          "encoding", 9,
          "ends", 8,
          "indent", 7,
          "language", 6,
          "format", 9,
          "size", 8);

  /** The bar for {@code s}. */
  public static Node<Message> view(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var row = new ArrayList<Node.Keyed<Message>>();
    var o = s.inUse().options();
    if (o.bool("diagnostics.button")) {
      ProblemsBar.items(s, k, row);
    } else {
      ConflictsBar.items(s, k, row);
    }
    var busy = ProblemsBar.activity(s);
    if (busy.isPresent()) {
      row.add(
          rank(
                  item(
                      k,
                      ui.row(
                              k.spinner(k.metrics(Kit.Size.XS).icon(), t.mutedForeground()),
                              k.text(busy.get(), Type.XS).color(t.mutedForeground()).maxLines(1))
                          .gap(t.space(1.5f))
                          .align(Align.CENTER)),
                  ProblemsBar.ACTIVITY)
              .key("activity"));
    } else if (!s.notice().isEmpty()) {
      row.add(
          rank(item(k, k.text(s.notice(), Type.XS).color(t.foreground()).noWrap()), NOTICE)
              .key("notice"));
    }
    ServersBar.items(s, k, row);
    ReadinessBar.items(s, k, row);
    row.add(ui.spacer().key("spacer"));
    for (var f : s.agent().view() ? List.<Status.Fact>of() : Status.facts(s)) {
      var label = k.text(f.text(), Type.XS).color(t.mutedForeground()).noWrap();
      var box =
          f.menu()
              .map(menu -> quiet(k, label).onPressAt(at -> new MenuMessage.Show(menu, at)))
              .or(() -> f.press().map(press -> quiet(k, label).onPress(press)))
              .orElseGet(() -> f.key().equals("caret") ? quiet(k, label) : item(k, label));
      int rank = RANKS.getOrDefault(f.key(), 0);
      row.add((rank > 0 ? rank(box, rank) : box).key(f.key()));
    }
    var terminals = s.terminals();
    if (o.bool("terminal.button")) {
      row.add(
          toggle(
                  k,
                  Icons.TERMINAL,
                  terminals.open() && terminals.shown().isPresent(),
                  new TerminalMessage.Toggle(),
                  o.bool("terminal.show_count_badge") ? terminals.tabs().size() : 0)
              .key("terminal"));
    }
    row.add(
        toggle(k, Icons.PANEL_RIGHT, s.agent().rightShown(), new WindowMessage.ToggleRight())
            .key("right"));
    return ui.column(
        k.separator(),
        ui.row(row)
            .align(Align.CENTER)
            .height(t.space(7))
            .padding(Insets.symmetric(0, t.space(1)))
            .background(t.statusBar())
            .access(Access.of(Role.REGION).label("Status bar")));
  }

  /** An icon toggle: dim until the pointer comes, tinted while its panel shows. */
  private static Node.Box<Message> toggle(Kit<Message> k, Icon icon, boolean on, Message press) {
    return toggle(k, icon, on, press, 0);
  }

  /**
   * {@link #toggle(Kit, Icon, boolean, Message)} with {@code count} after the icon, when above 0.
   */
  private static Node.Box<Message> toggle(
      Kit<Message> k, Icon icon, boolean on, Message press, int count) {
    var t = k.theme();
    var tint = on ? t.selectedForeground() : t.mutedForeground();
    var parts = new ArrayList<Node<Message>>();
    parts.add(k.icon(icon, k.metrics(Kit.Size.SM).icon()).color(tint));
    if (count > 0) {
      parts.add(k.text(String.valueOf(count), Type.XS).color(tint));
    }
    var button = k.item(Kit.Size.XS, on, parts).onPress(press);
    return rank(k.tips().apply(press).map(button::tooltip).orElse(button), RIGHT_TOGGLES);
  }

  /** {@code box} that gives up its width at {@code rank}: all of it at once, never a half icon. */
  static Node.Box<Message> rank(Node.Box<Message> box, int rank) {
    return box.giveUp(rank).clip();
  }

  /** A status item: its side padding makes the gaps, so an item that gives up takes its gap. */
  static Node.Box<Message> item(Kit<Message> k, Node<Message> content) {
    return k.ui()
        .row(content)
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, k.theme().space(1.5f)));
  }

  /** {@code content} as a quiet item of the bar: a veil under the pointer. */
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
