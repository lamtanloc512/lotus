package lotus.studio.ui.agent;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.agent.Detail;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.Trajectory;
import lotus.studio.ui.agent.Ids.Hashed;
import lotus.studio.ui.agent.Ids.Same;

/**
 * The detail of the Trajectory row picked, beside the rows (ADR 0133): its tag, turn and step, a
 * button that shows it in the chat and one that closes it, then the tabs Summary, Preview, Raw and
 * Source over one scrolled reading of its item ({@link Detail}). The last pane drawn is kept while
 * its item, pane and theme are the same, so a streamed word elsewhere draws none of it. Pure view.
 */
final class DetailView {

  private DetailView() {}

  /** The longest text the Raw and Source panes lay out; the rest is said, not drawn. */
  static final int SHOWN = 200_000;

  private record Drawn(
      Same item,
      Same stamp,
      Same row,
      Detail.Pane pane,
      Hashed theme,
      String session,
      String mono) {}

  private static volatile Drawn lastKey;
  private static volatile Node<Message> lastNode;

  /**
   * The pane for {@code row} of {@code session}, whose item {@code found} names, showing {@code
   * pane}.
   */
  static Node<Message> view(
      String session,
      Trajectory.Row row,
      Detail.Found found,
      Detail.Pane pane,
      String mono,
      Kit<Message> k) {
    var key =
        new Drawn(
            new Same(found.item()),
            new Same(found.stamp()),
            new Same(row),
            pane,
            new Hashed(k.theme()),
            session,
            mono);
    if (key.equals(lastKey) && lastNode != null) {
      return lastNode;
    }
    var node = draw(session, row, found, pane, mono, k);
    lastKey = key;
    lastNode = node;
    return node;
  }

  private static Node<Message> draw(
      String session,
      Trajectory.Row row,
      Detail.Found found,
      Detail.Pane pane,
      String mono,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var where =
        "Turn "
            + row.turn()
            + " · Step "
            + Math.max(1, row.step())
            + row.agent().map(a -> " · " + a).orElse("");
    var head =
        ui.row(
                TrajectoryView.tag(row.tag(), k),
                k.text(where, Type.XS)
                    .fontFamily(t.fonts().mono())
                    .color(look.muted())
                    .maxLines(1)
                    .giveUp(1),
                ui.row().grow(1),
                k.iconButton(
                    Icons.MESSAGE_SQUARE,
                    (Message) new HeaderMessage.Open(session, row.item()),
                    Kit.Size.XS,
                    "Show in Chat"),
                k.iconButton(Icons.X, (Message) new HeaderMessage.Unpick(), Kit.Size.XS, "Close"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(10))
            .padding(Insets.symmetric(0, t.space(3)));
    var body =
        ui.column(content(found, pane, mono, k))
            .padding(Insets.symmetric(t.space(3), t.space(4)))
            .scrollY()
            .grow(1)
            .key("detail-" + pane.name());
    return ui.column(
            head,
            tabs(pane, k),
            ui.row().height(Math.max(0.5f, AgentView.HAIRLINE)).background(look.hairline()),
            body)
        .grow(1)
        .background(look.page())
        .access(Access.of(Role.REGION).label("Detail"));
  }

  /** The tabs: a label each, the shown one in the ink over the accent's line. */
  private static Node<Message> tabs(Detail.Pane shown, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var row = new ArrayList<Node.Keyed<Message>>();
    for (var pane : Detail.Pane.values()) {
      boolean on = pane == shown;
      var label =
          k.text(pane.title(), Type.SM)
              .color(on ? look.ink() : look.muted())
              .fontWeight(on ? FontWeight.MEDIUM : FontWeight.REGULAR)
              .noWrap();
      var line = ui.row().height(2).radius(1);
      row.add(
          ui.column(
                  ui.column(ui.spacer(), label, ui.spacer()).grow(1),
                  on ? line.background(look.accent()) : line)
              .padding(Insets.symmetric(0, t.space(1)))
              .hover(Style.empty().color(look.ink()))
              .onPress(new HeaderMessage.Pane(pane))
              .access(Access.of(Role.TAB).label(pane.title()).selected(on))
              .key(pane.name()));
    }
    return ui.row(row)
        .gap(t.space(4))
        .height(t.space(8))
        .padding(Insets.symmetric(0, t.space(3)))
        .access(Access.of(Role.TAB_LIST).label("Read the item as"));
  }

  private static Node<Message> content(
      Detail.Found found, Detail.Pane pane, String mono, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    return switch (pane) {
      case SUMMARY -> {
        var parts = new ArrayList<Node<Message>>();
        parts.add(facts(Detail.facts(found, ZoneId.systemDefault()), k));
        var preview = Detail.preview(found.item());
        if (!preview.isBlank()) {
          parts.add(
              k.text("Preview", Type.SM)
                  .fontWeight(FontWeight.MEDIUM)
                  .color(look.muted())
                  .noWrap());
          parts.add(
              AgentView.reply(
                  preview.length() > 1_200 ? preview.substring(0, 1_200) + "…" : preview, k));
        }
        @SuppressWarnings("unchecked")
        Node<Message>[] column = parts.toArray(Node[]::new);
        yield ui.column(column).gap(t.space(3));
      }
      case PREVIEW -> {
        var preview = Detail.preview(found.item());
        yield preview.isBlank()
            ? k.text("Nothing to show.", Type.SM).color(look.muted())
            : AgentView.reply(preview, k);
      }
      case RAW -> code(Detail.raw(found.item()), mono, k);
      case SOURCE -> code(Detail.source(found.item()), mono, k);
    };
  }

  /** The Summary's facts: a muted label and its value a line each. */
  private static Node<Message> facts(List<Detail.Fact> facts, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var look = ChatLook.of(t);
    var rows = new ArrayList<Node<Message>>(facts.size());
    for (var f : facts) {
      rows.add(
          ui.row(
                  k.text(f.label(), Type.SM).color(look.muted()).noWrap().width(120),
                  k.text(f.value(), Type.SM).color(look.ink()).grow(1).width(0))
              .gap(t.space(2))
              .align(Align.START));
    }
    @SuppressWarnings("unchecked")
    Node<Message>[] column = rows.toArray(Node[]::new);
    return ui.column(column).gap(t.space(1.5f)).selectable();
  }

  /** {@code text} as it is, in the code font, wrapped, to select and copy. */
  private static Node<Message> code(String text, String mono, Kit<Message> k) {
    var t = k.theme();
    var look = ChatLook.of(t);
    var shown =
        text.length() > SHOWN
            ? text.substring(0, SHOWN) + "\n… " + (text.length() - SHOWN) + " more characters"
            : text;
    return k.ui()
        .column(
            k.text(shown.isEmpty() ? " " : shown, Type.SM)
                .fontFamily(mono)
                .fontSize(12.5f * t.textScale())
                .lineHeight(1.5f)
                .color(look.ink()))
        .selectable();
  }
}
