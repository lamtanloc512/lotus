package lotus.studio.ui.panes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.FontWeight;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.ui.editor.EditorView;
import lotus.studio.ui.files.FileSymbols;

/**
 * The editor area as split panes: each pane a tab strip over its editor ({@link EditorView#pane}),
 * a divider between two panes that drags, and, while a tab is dragged, the zones of each pane it
 * can be dropped on, the one it would land on tinted.
 *
 * <p>Every pane is a layer of one stack, keyed by its id and placed at its room ({@link
 * Panes#rooms}) by spacers that grow by the room's fractions, so a pane's place in the tree does
 * not depend on the tree of splits: splitting, closing another pane or dragging a divider leaves
 * each pane's editor where it was, with its caret, scroll and undo. The dividers are layers above
 * the panes. A pane that is not focused sends what its strip and editor send through {@link
 * PanesMessage.In}, which focuses it first. Pure view.
 */
public final class PaneView {

  private PaneView() {}

  /** How wide a divider's grip is, in spacing units. */
  private static final float GRIP = 1.5f;

  /** A pane's layer's key. */
  public record PaneKey(int leaf) {}

  /** A divider's layer's key. */
  public record DividerKey(int split) {}

  /** The editor area for {@code s}, or {@code empty} while no file is open. */
  public static Node<Message> area(Studio s, Kit<Message> k, Node<Message> empty) {
    var e = s.editors();
    if (e.tabs().isEmpty()) {
      return empty;
    }
    var ui = k.ui();
    var p = e.panes();
    var rooms = p.rooms();
    var layers = new ArrayList<Node.Keyed<Message>>();
    for (var leaf : p.leaves()) {
      var inside = leaf(s, k, leaf, leaf.id() == p.focusedLeaf().id());
      layers.add(placed(ui, rooms.get(leaf.id()), inside).key(new PaneKey(leaf.id())));
    }
    for (var split : p.splits()) {
      layers.add(
          placed(ui, rooms.get(split.id()), divider(k, split))
              .passThrough(true)
              .key(new DividerKey(split.id())));
    }
    return new Node.Box<>(Axis.STACK, List.copyOf(layers), Style.empty(), List.of()).grow(1);
  }

  /**
   * {@code inside} placed at {@code room} of the area: spacers before and after it on each axis
   * grow by the room's fractions, so its path is the same wherever the room is.
   */
  private static Node.Box<Message> placed(
      Ui<Message> ui, Panes.Room room, Node.Box<Message> inside) {
    float right = Math.max(0, 1 - room.x() - room.width());
    float bottom = Math.max(0, 1 - room.y() - room.height());
    var across =
        ui.row(
                ui.column().grow(room.x()).width(0),
                inside.grow(room.width()).width(0),
                ui.column().grow(right).width(0))
            .grow(room.height())
            .height(0);
    return ui.column(ui.row().grow(room.y()).height(0), across, ui.row().grow(bottom).height(0))
        .grow(1)
        .passThrough(true);
  }

  /**
   * The grip of split {@code split}: a thin line across its middle that drags the ratio, with the
   * room of the split around it letting the pointer through.
   */
  private static Node.Box<Message> divider(Kit<Message> k, Panes.Split split) {
    var ui = k.ui();
    var t = k.theme();
    boolean row = split.axis() == Axis.ROW;
    var line = (row ? ui.row().width(1) : ui.row().height(1)).background(t.border());
    var grip =
        (row
                ? ui.row(ui.spacer(), line, ui.spacer()).width(t.space(GRIP))
                : ui.column(ui.spacer(), line, ui.spacer()).height(t.space(GRIP)))
            .passThrough(false)
            .onDrag(split.axis(), d -> new PanesMessage.Resize(split.id(), split.axis(), d));
    var first = ui.column().grow(split.ratio());
    var second = ui.column().grow(1 - split.ratio());
    return row
        ? ui.row(first.width(0), grip, second.width(0))
        : ui.column(first.height(0), grip, second.height(0));
  }

  /** Pane {@code l}: its tab strip over the editor of the file it shows. */
  private static Node.Box<Message> leaf(Studio s, Kit<Message> k, Panes.Leaf l, boolean focused) {
    var e = s.editors();
    UnaryOperator<Message> via = focused ? m -> m : m -> new PanesMessage.In(l.id(), m);
    var strip = strip(s, k, l, focused);
    var shown = l.shown().flatMap(e::tab);
    if (shown.isEmpty()) {
      return k.ui().column(strip, k.ui().spacer()).grow(1).passThrough(false);
    }
    UnaryOperator<Node<Message>> frame =
        body -> {
          var box = k.ui().column(body).grow(1);
          return droppable(
              s, k, l.id(), focused ? box : box.onPress(new PanesMessage.Focus(l.id())));
        };
    var pane = EditorView.pane(s, k, shown.get(), strip, focused, via, frame);
    return k.ui().column(pane).grow(1).passThrough(false);
  }

  /**
   * Pane {@code l}'s tab strip: a pill per file it holds, each pressed to show it, closed in this
   * pane, or dragged; and, when the area is split, a button that closes the pane.
   */
  private static Node<Message> strip(Studio s, Kit<Message> k, Panes.Leaf l, boolean focused) {
    var ui = k.ui();
    var t = k.theme();
    var e = s.editors();
    var drop = e.panes().drop();
    var tabs = new ArrayList<Node.Keyed<Message>>();
    for (var file : l.tabs()) {
      e.tab(file)
          .ifPresent(
              tab -> tabs.add(pill(k, l, tab, focused, drop.filter(d -> lands(d, l, file)))));
    }
    var pills = ui.row(tabs).gap(t.space(0.5f)).align(Align.CENTER).grow(1).scrollX();
    var row =
        (e.panes().split()
                ? ui.row(
                    pills,
                    k.iconButton(
                        Icons.X, new PanesMessage.ClosePane(l.id()), Kit.Size.XS, "Close Pane"))
                : ui.row(pills))
            .gap(t.space(1))
            .align(Align.CENTER);
    var landing =
        drop.flatMap(Panes.Drop::strip)
            .filter(x -> x.leaf() == l.id() && x.onto().isEmpty())
            .isPresent();
    var box =
        row.padding(Insets.symmetric(t.space(1), t.space(1)))
            .background(focused ? t.card() : t.muted().withAlpha(0.5));
    if (landing) {
      box = box.border(1, t.primary());
    }
    return box.key(new Panes.StripKey(l.id()));
  }

  private static boolean lands(Panes.Drop d, Panes.Leaf l, Path file) {
    return d.strip()
        .filter(x -> x.leaf() == l.id() && x.onto().equals(Optional.of(file)))
        .isPresent();
  }

  private static Node.Keyed<Message> pill(
      Kit<Message> k, Panes.Leaf l, Tab tab, boolean focused, Optional<Panes.Drop> landing) {
    var ui = k.ui();
    var t = k.theme();
    var file = tab.file();
    boolean shown = l.shown().filter(file::equals).isPresent();
    Message close = new PanesMessage.CloseIn(l.id(), file);
    Node<Message> end =
        tab.dirty()
            ? k.icon(Icons.DOT, 16)
            : k.iconButton(Icons.X, close, Kit.Size.XS, "Close (⌘W)");
    var name =
        k.text(tab.name(), Type.SM)
            .fontWeight(shown ? FontWeight.MEDIUM : FontWeight.REGULAR)
            .color(shown && focused ? t.foreground() : t.mutedForeground())
            .maxLines(1);
    var pill =
        ui.row(FileSymbols.file(k, tab.name()), name, end)
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.of(t.space(1), t.space(1), t.space(1), t.space(2.5f)))
            .radius(t.radius())
            .hover(Style.empty().background(t.accent()))
            .onPress(new PanesMessage.ShowIn(l.id(), file))
            .onDrag(Axis.ROW, d -> new PanesMessage.DragTab(l.id(), file, d));
    if (shown) {
      pill =
          focused
              ? pill.background(t.background()).border(1, t.border())
              : pill.border(1, t.border());
    }
    if (landing.isPresent()) {
      pill = pill.border(1, t.primary());
    }
    return pill.key(new Panes.TabKey(l.id(), file));
  }

  /**
   * {@code inside}, the body of pane {@code leaf}, with the zones a dragged tab can be dropped on
   * over it: a quarter of its width on the left and right, a quarter of its height above and below
   * between them, the middle the rest. They are laid out only while a tab is dragged; otherwise the
   * layer above lets the pointer through. Where the tab would land is tinted: the half of the pane
   * a new pane would take, or all of it for the middle.
   */
  private static Node<Message> droppable(Studio s, Kit<Message> k, int leaf, Node<Message> inside) {
    var ui = k.ui();
    var t = k.theme();
    var drop = s.editors().panes().drop();
    if (drop.isEmpty()) {
      return ui.stack(inside, ui.column().passThrough(true)).grow(1).height(0);
    }
    var middle =
        ui.column(
                ui.column().grow(1).height(0).key(new Panes.Target(leaf, Panes.Zone.TOP)),
                ui.column().grow(2).height(0).key(new Panes.Target(leaf, Panes.Zone.CENTER)),
                ui.column().grow(1).height(0).key(new Panes.Target(leaf, Panes.Zone.BOTTOM)))
            .grow(2)
            .width(0);
    var zones =
        ui.row(
            ui.column().grow(1).width(0).key(new Panes.Target(leaf, Panes.Zone.LEFT)),
            middle,
            ui.column().grow(1).width(0).key(new Panes.Target(leaf, Panes.Zone.RIGHT)));
    var landing =
        drop.get()
            .target()
            .filter(z -> z.leaf() == leaf)
            .or(() ->
                drop.get()
                    .strip()
                    .filter(l -> l.leaf() == leaf && l.leaf() != drop.get().from())
                    .map(l -> new Panes.Target(leaf, Panes.Zone.CENTER)));
    Node<Message> tint = ui.column();
    if (landing.isPresent()) {
      var lit =
          ui.column()
              .grow(1)
              .background(t.primary().withAlpha(0.16))
              .border(2, t.primary().withAlpha(0.6))
              .radius(t.radius());
      var rest = ui.column().grow(1);
      tint =
          switch (landing.get().zone()) {
            case CENTER -> ui.column(lit);
            case LEFT -> ui.row(lit.width(0), rest.width(0));
            case RIGHT -> ui.row(rest.width(0), lit.width(0));
            case TOP -> ui.column(lit.height(0), rest.height(0));
            case BOTTOM -> ui.column(rest.height(0), lit.height(0));
          };
    }
    return ui.stack(inside, ui.stack(tint, zones)).grow(1).height(0);
  }
}
