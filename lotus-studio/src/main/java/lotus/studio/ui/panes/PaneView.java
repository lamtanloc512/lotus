package lotus.studio.ui.panes;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.api.Style;
import lotus.api.Ui;
import lotus.git.Git;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.Panes;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.panes.PanesMessage;
import lotus.studio.domain.settings.Options;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.ui.KeyLabels;
import lotus.studio.ui.editor.EditorView;
import lotus.studio.ui.files.FileSymbols;
import lotus.studio.ui.git.GitMarks;
import lotus.studio.ui.lsp.ReferencesView;

/**
 * The editor area as split panes: each pane a tab strip over its editor ({@link EditorView#pane})
 * while the area is split (one pane's pills are in the title bar, {@link #titleStrip}), a divider
 * between two panes that drags, and, while a tab is dragged, the zones of each pane it can be
 * dropped on, the one it would land on tinted.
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

  /** How wide a divider is, in points: the room between two panes, which its grip covers. */
  private static final float DIVIDER = 8;

  /** A pane's layer's key. */
  public record PaneKey(int leaf) {}

  /** A divider's layer's key. */
  public record DividerKey(int split) {}

  /** The editor area for {@code s}, or {@code empty} while no file is open. */
  public static Node<Message> area(Studio s, Kit<Message> k, Node<Message> empty) {
    var e = s.editors();
    if (e.tabs().isEmpty()) {
      var drop = e.panes().drop();
      if (drop.isEmpty()) {
        return empty;
      }
      var leaf = e.panes().focusedLeaf().id();
      boolean lit = drop.flatMap(Panes.Drop::target).filter(z -> z.leaf() == leaf).isPresent();
      var zone =
          k.ui()
              .column()
              .grow(1)
              .background(lit ? k.theme().primary().withAlpha(0.12) : lotus.api.Color.TRANSPARENT)
              .key(new Panes.Target(leaf, Panes.Zone.CENTER));
      return k.ui().stack(empty, zone).grow(1);
    }
    var ui = k.ui();
    var p = e.panes();
    var rooms = p.rooms();
    var layers = new ArrayList<Node.Keyed<Message>>();
    for (var leaf : p.leaves()) {
      var inside = leaf(s, k, leaf, leaf.id() == p.focusedLeaf().id());
      var room = rooms.get(leaf.id());
      layers.add(placed(ui, room, apart(ui, room, inside)).key(new PaneKey(leaf.id())));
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
   * {@code inside} with half a divider's room left on each side of {@code room} that meets another
   * pane, so two panes stand a divider apart with its line in the middle.
   */
  private static Node.Box<Message> apart(
      Ui<Message> ui, Panes.Room room, Node.Box<Message> inside) {
    float half = DIVIDER / 2;
    float top = room.y() > 0 ? half : 0;
    float left = room.x() > 0 ? half : 0;
    float right = room.x() + room.width() < 1 ? half : 0;
    float bottom = room.y() + room.height() < 1 ? half : 0;
    return ui.column(inside.grow(1)).padding(Insets.of(top, right, bottom, left)).passThrough(true);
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
                ? ui.row(ui.spacer(), line, ui.spacer()).width(DIVIDER)
                : ui.column(ui.spacer(), line, ui.spacer()).height(DIVIDER))
            .passThrough(false)
            .onDrag(split.axis(), d -> new PanesMessage.Resize(split.id(), split.axis(), d));
    var first = ui.column().grow(split.ratio());
    var second = ui.column().grow(1 - split.ratio());
    return row
        ? ui.row(first.width(0), grip, second.width(0))
        : ui.column(first.height(0), grip, second.height(0));
  }

  /**
   * Pane {@code l}: its tab strip over the editor of the file it shows. While the area is split,
   * the body of a pane without the focus shows at {@code active_pane_modifiers.inactive_opacity},
   * and the focused pane has a border {@code active_pane_modifiers.border_size} wide.
   */
  private static Node.Box<Message> leaf(Studio s, Kit<Message> k, Panes.Leaf l, boolean focused) {
    var e = s.editors();
    var o = s.inUse().options();
    boolean split = e.panes().split();
    float opacity = o.number("active_pane_modifiers.inactive_opacity");
    int border = o.integer("active_pane_modifiers.border_size");
    UnaryOperator<Message> via = focused ? m -> m : m -> new PanesMessage.In(l.id(), m);
    var strip = strip(s, k, l, focused);
    var shown = l.shown().flatMap(e::tab);
    if (shown.isEmpty()) {
      return bordered(
          k,
          k.ui().column(strip, k.ui().spacer()).grow(1).passThrough(false),
          split && focused,
          border);
    }
    UnaryOperator<Node<Message>> frame =
        body -> {
          var box = k.ui().column(body).grow(1);
          if (split && !focused && opacity < 1) {
            box = box.opacity(opacity);
          }
          return droppable(
              s, k, l.id(), focused ? box : box.onPress(new PanesMessage.Focus(l.id())));
        };
    var pane = EditorView.pane(s, k, shown.get(), strip, focused, via, frame);
    return bordered(k, k.ui().column(pane).grow(1).passThrough(false), split && focused, border);
  }

  /** {@code pane} with a border {@code width} wide in the accent colour when {@code on}. */
  private static Node.Box<Message> bordered(
      Kit<Message> k, Node.Box<Message> pane, boolean on, int width) {
    return on && width > 0 ? pane.border(width, k.theme().primary()) : pane;
  }

  /**
   * Pane {@code l}'s tab strip while the area is split: its pills, then a button that closes the
   * pane, on the page's colour in the focused pane and faded in the others, a line under it; an
   * empty row while the area is one pane, whose pills are in the title bar ({@link #titleStrip}).
   */
  private static Node<Message> strip(Studio s, Kit<Message> k, Panes.Leaf l, boolean focused) {
    var ui = k.ui();
    var t = k.theme();
    var e = s.editors();
    if (!e.panes().split()) {
      return ui.row();
    }
    var row =
        ui.row(
                s.inUse().options().bool("tab_bar.show") ? pills(s, k, l) : ui.row(),
                ui.spacer(),
                k.iconButton(
                    Icons.X, new PanesMessage.ClosePane(l.id()), Kit.Size.XS, "Close Pane"))
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)))
            .background(focused ? t.background() : t.muted().withAlpha(0.5));
    return ui.column(landing(s, k, l, row), k.separator()).key(new Panes.StripKey(l.id()));
  }

  /**
   * The pills of pane {@code l} as the title bar shows them while the area is one pane: a row the
   * tabs dragged in it land on.
   */
  public static Node<Message> titleStrip(Studio s, Kit<Message> k, Panes.Leaf l) {
    return landing(s, k, l, pills(s, k, l)).key(new Panes.StripKey(l.id()));
  }

  /** {@code row}: where a dragged tab lands is marked by the pills' bars ({@link #pills}). */
  private static Node.Box<Message> landing(
      Studio s, Kit<Message> k, Panes.Leaf l, Node.Box<Message> row) {
    return row;
  }

  /** The bar that marks where a dragged tab lands (ADR 0137): the primary colour, two wide. */
  private static Node.Box<Message> bar(Kit<Message> k) {
    var t = k.theme();
    return k.ui().row().width(2).height(t.space(5)).radius(1).background(t.primary());
  }

  /**
   * A pill per file pane {@code l} holds, each pressed to show it, closed in this pane, or dragged.
   */
  private static Node.Box<Message> pills(Studio s, Kit<Message> k, Panes.Leaf l) {
    var ui = k.ui();
    var e = s.editors();
    var drop = e.panes().drop();
    var tabs = new ArrayList<Node.Keyed<Message>>();
    for (var file : l.tabs()) {
      e.tab(file)
          .ifPresent(tab -> tabs.add(pill(s, k, l, tab, drop.filter(d -> lands(d, l, file)))));
    }
    boolean atEnd =
        drop.flatMap(Panes.Drop::strip)
            .filter(x -> x.leaf() == l.id() && x.onto().isEmpty())
            .isPresent();
    if (atEnd) {
      tabs.add(bar(k).key("drop-end"));
    }
    return ui.row(tabs)
        .gap(k.theme().space(1))
        .align(Align.CENTER)
        .access(Access.of(Role.TAB_LIST).label("Open files"));
  }

  private static boolean lands(Panes.Drop d, Panes.Leaf l, Path file) {
    return d.strip()
        .filter(x -> x.leaf() == l.id() && x.onto().equals(Optional.of(file)))
        .isPresent();
  }

  /**
   * Tab {@code tab}'s pill in pane {@code l}: its file's picture, its name, and a close button, or
   * a dot while it has unsaved edits, which closes it too; as the settings say, without the
   * picture, without the close button or with it on the left, and its name in its file's git
   * colour. The preview tab's name is in italics; a double click keeps it.
   */
  private static Node.Keyed<Message> pill(
      Studio s, Kit<Message> k, Panes.Leaf l, Tab tab, Optional<Panes.Drop> landing) {
    var o = s.inUse().options();
    var file = tab.file();
    if (landing.isPresent() || tab instanceof Tab.Results || tab instanceof Tab.Term) {
      return pill(s, k, l, tab, landing, o);
    }
    var tint =
        o.bool("tabs.git_status") && !o.bool("git.disable_git") && !tab.untitled()
            ? GitMarks.tint(s.git().repo(), file, false).orElse(null)
            : null;
    var key =
        new PillKey(
            l.id(),
            file,
            tab.name(),
            tab.dirty(),
            l.shown().filter(file::equals).isPresent(),
            s.editors().previewing(file),
            o.bool("tabs.file_icons"),
            o.text("tabs.show_close_button"),
            o.text("tabs.close_position"),
            tint);
    synchronized (PILLS) {
      if (pilledIn != k.theme()) {
        PILLS.clear();
        pilledIn = k.theme();
      }
      var kept = PILLS.get(key);
      if (kept == null) {
        kept = pill(s, k, l, tab, landing, o);
        PILLS.put(key, kept);
      }
      return kept;
    }
  }

  /**
   * What a file's pill is drawn from, besides the theme: the same values draw the same node, so a
   * frame that changes no pill builds none.
   */
  private record PillKey(
      int leaf,
      Path file,
      String title,
      boolean dirty,
      boolean shown,
      boolean preview,
      boolean icons,
      String closeButton,
      String closePosition,
      Git.Tint tint) {}

  private static final int PILLS_KEPT = 512;

  private static Theme pilledIn;

  private static final Map<PillKey, Node.Keyed<Message>> PILLS =
      new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<PillKey, Node.Keyed<Message>> eldest) {
          return size() > PILLS_KEPT;
        }
      };

  private static Node.Keyed<Message> pill(
      Studio s, Kit<Message> k, Panes.Leaf l, Tab tab, Optional<Panes.Drop> landing, Options o) {
    var ui = k.ui();
    var t = k.theme();
    boolean icons = o.bool("tabs.file_icons");
    boolean closeButtons = o.text("tabs.show_close_button").equals("always");
    boolean closeLeft = o.text("tabs.close_position").equals("left");
    var file = tab.file();
    boolean shown = l.shown().filter(file::equals).isPresent();
    Message close = new PanesMessage.CloseIn(l.id(), file);
    Node<Message> end =
        tab.dirty()
            ? k.slot(k.tabDot(t.foreground().withAlpha(0.6))).onPress(close)
            : closeButtons
                ? k.iconButton(Icons.X, close, Kit.Size.XS, "Close (" + KeyLabels.of("mod-w") + ")")
                : ui.row();
    boolean problems =
        tab instanceof Tab.Results r && r.view().query().kind() == References.Kind.PROBLEMS;
    Node<Message> lead =
        problems
            ? ReferencesView.problemsLead(s, k)
            : tab instanceof Tab.Results
                ? k.tabIcon(Icons.SEARCH, shown)
                : tab instanceof Tab.Term
                    ? k.tabIcon(Icons.TERMINAL, shown)
                    : icons ? FileSymbols.file(k, tab.name()) : ui.row();
    boolean preview = tab instanceof Tab.Results r ? r.preview() : s.editors().previewing(file);
    var title =
        problems
            ? ReferencesView.problemsTitle(s)
            : tab instanceof Tab.Term term
                ? s.terminals().tab(term.id()).map(TermTab::title).orElse("Terminal")
                : tab.name();
    Message show = new PanesMessage.ShowIn(l.id(), file);
    var pill =
        closeLeft
            ? k.tab(
                ui.row(end, lead).gap(t.space(1)).align(Align.CENTER),
                title,
                shown,
                preview,
                ui.row(),
                show)
            : k.tab(lead, title, shown, preview, end, show);
    if (o.bool("tabs.git_status") && !o.bool("git.disable_git") && !tab.untitled()) {
      var tint = GitMarks.tint(s.git().repo(), file, false);
      if (tint.isPresent()) {
        pill = named(pill, Style.empty().color(GitMarks.color(tint.get(), t)));
      }
    }
    pill =
        pill.onMiddlePress(close)
            .onDoublePress(new PanesMessage.In(l.id(), new EditorMessage.Keep(file)))
            .onDrag(Axis.ROW, d -> new PanesMessage.DragTab(l.id(), file, d))
            .onContextMenu(a ->
                new PanesMessage.In(
                    l.id(),
                    new MenuMessage.Show(
                        tab instanceof Tab.Term term
                            ? new ContextMenu.TerminalTab(term.id())
                            : new ContextMenu.OnTab(file),
                        a)));
    if (landing.isPresent()) {
      var files = s.editors().tabs().stream().map(Tab::file).toList();
      boolean after = Panes.after(files, landing.get().file(), file);
      var marker =
          (after ? ui.row(ui.spacer(), bar(k)) : ui.row(bar(k), ui.spacer()))
              .align(Align.CENTER)
              .passThrough(true);
      return new Node.Box<Message>(Axis.STACK, List.of(pill, marker), Style.empty(), List.of())
          .key(new Panes.TabKey(l.id(), file));
    }
    return pill.key(new Panes.TabKey(l.id(), file));
  }

  /** {@code item} with {@code style} on its name: its first text, the icons being boxes. */
  private static Node.Box<Message> named(Node.Box<Message> item, Style style) {
    var children = new ArrayList<Node<Message>>();
    boolean named = false;
    for (var c : item.children()) {
      if (!named && c instanceof Node.Text<Message> name) {
        children.add(name.style(style));
        named = true;
      } else {
        children.add(c);
      }
    }
    return new Node.Box<>(item.axis(), children, item.style(), item.handlers());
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
