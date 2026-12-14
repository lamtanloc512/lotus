package lotus.studio.ui.terminal;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Cells;
import lotus.api.FontWeight;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.core.vt.TermCells;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.TermColors;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.terminal.TermStatus;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.domain.terminal.Terminals;
import lotus.studio.ui.KeyLabels;

/**
 * The terminal panel under the editor, while it is open: an edge that drags its height, a bar of
 * tab pills (a spinner while a task runs, a dot for how it ended or for output not seen), New
 * Terminal after them, a running task's Stop or how it ended, Close, and the shown terminal's
 * screen as a grid that takes keys, typed text, pastes, the mouse and its size. Only the rows in
 * view are drawn, so a frame costs the same however long the scrollback is. Pure view.
 */
public final class TerminalView {

  private TerminalView() {}

  /** The size of a terminal's text. */
  static final float TEXT_SIZE = 13;

  /** A terminal line's height, as a multiple of the text's size. */
  static final float LINE_HEIGHT = 1.3f;

  /** The least APCA contrast a cell's text keeps on its background. */
  static final int MINIMUM_CONTRAST = 45;

  /** The panel, when it is open and has a tab to show. */
  public static Optional<Node<Message>> panel(Studio s, Kit<Message> k) {
    var p = s.terminals();
    var shown = p.shown();
    if (!p.open() || shown.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var pills = new ArrayList<Node.Keyed<Message>>();
    var drop = p.drop();
    var order = p.tabs().stream().map(TermTab::id).toList();
    for (var tab : p.panel()) {
      var pill = pill(k, tab, tab.id() == p.active());
      var landing = drop.filter(d -> d.onto().filter(o -> o == tab.id()).isPresent());
      if (landing.isPresent()) {
        boolean after =
            order.indexOf(landing.get().dragged()) < order.indexOf(tab.id())
                && order.contains(landing.get().dragged())
                && !p.docked().contains(landing.get().dragged());
        var marker =
            (after ? ui.row(ui.spacer(), dropBar(k)) : ui.row(dropBar(k), ui.spacer()))
                .align(Align.CENTER)
                .passThrough(true);
        pills.add(
            new Node.Box<Message>(Axis.STACK, List.of(pill, marker), Style.empty(), List.of())
                .key(new Terminals.PillKey(tab.id())));
      } else {
        pills.add(pill.key(new Terminals.PillKey(tab.id())));
      }
    }
    if (drop.filter(d -> d.onto().isEmpty()).isPresent()) {
      pills.add(dropBar(k).key("drop-end"));
    }
    var bar =
        ui.row(
                ui.row(pills).gap(t.space(1)).align(Align.CENTER).key(new Terminals.StripKey()),
                k.iconButton(
                    Icons.PLUS,
                    (Message) new TerminalMessage.NewShell(),
                    Kit.Size.XS,
                    "New Terminal"),
                s.inUse().options().bool("terminal.toolbar.breadcrumbs")
                    ? k.text(shown.get().title(), Type.XS)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .giveUp(1)
                    : ui.row(),
                ui.spacer(),
                note(k, shown.get()),
                k.iconButton(
                    Icons.X,
                    (Message) new TerminalMessage.Toggle(),
                    Kit.Size.XS,
                    "Hide (" + KeyLabels.of("ctrl-backquote") + ")"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var edge = ui.row().height(t.space(1)).onDrag(Axis.COLUMN, d -> new TerminalMessage.Resize(d));
    return Optional.of(
        ui.column(edge, k.separator(), ui.column(bar, grid(s, k, shown.get())).grow(1))
            .height(p.height())
            .shrinkTo(Terminals.MIN)
            .background(t.background())
            .onKey("mod-c", new TerminalMessage.Copy(shown.get().id()))
            .onKey("ctrl-shift-c", new TerminalMessage.Copy(shown.get().id())));
  }

  private static Node.Box<Message> pill(Kit<Message> k, TermTab tab, boolean shown) {
    var t = k.theme();
    Node<Message> lead =
        switch (tab.status()) {
          case TermStatus.Ended(var exit) ->
              k.tabDot(exit.success() ? t.success() : t.destructive());
          case TermStatus.Running r ->
              !tab.shell()
                  ? k.tabSpinner()
                  : tab.unseen() && !shown ? k.tabDot(t.info()) : k.tabIcon(Icons.TERMINAL, shown);
        };
    var title = tab.title().length() > 24 ? tab.title().substring(0, 23) + "…" : tab.title();
    return k.tab(
            lead,
            title,
            shown,
            false,
            k.iconButton(Icons.X, (Message) new TerminalMessage.Close(tab.id()), Kit.Size.XS),
            (Message) new TerminalMessage.Pick(tab.id()))
        .onMiddlePress(new TerminalMessage.Close(tab.id()))
        .onDrag(Axis.ROW, d -> new TerminalMessage.DragTab(tab.id(), d))
        .onContextMenu(a -> new MenuMessage.Show(new ContextMenu.TerminalTab(tab.id()), a));
  }

  /** The bar a dragged tab would land at: two points wide, in the primary colour. */
  private static Node.Box<Message> dropBar(Kit<Message> k) {
    var t = k.theme();
    return k.ui().row().width(2).height(t.space(5)).radius(1).background(t.primary());
  }

  /**
   * What the bar says of the shown tab: how far back it is scrolled; for a task, that it runs, with
   * Stop, or how it ended.
   */
  private static Node<Message> note(Kit<Message> k, TermTab tab) {
    var ui = k.ui();
    var t = k.theme();
    return switch (tab.status()) {
      case TermStatus.Running r -> {
        var parts = new ArrayList<Node.Keyed<Message>>();
        if (tab.scroll() > 0) {
          parts.add(
              quiet(
                      k,
                      Icons.ARROW_DOWN,
                      tab.scroll() + " lines back",
                      new TerminalMessage.Scroll(tab.id(), -tab.scroll()))
                  .key("back"));
        }
        if (!tab.shell()) {
          parts.add(
              ui.row(
                      k.spinner(12, t.info()),
                      k.text("Running", Type.XS).color(t.mutedForeground()).noWrap())
                  .gap(t.space(1))
                  .align(Align.CENTER)
                  .key("running"));
          parts.add(quiet(k, Icons.SQUARE, "Stop", new TerminalMessage.Stop(tab.id())).key("stop"));
        }
        yield ui.row(parts).gap(t.space(2)).align(Align.CENTER);
      }
      case TermStatus.Ended(var exit) ->
          k.text(TerminalRules.ended(exit), Type.XS)
              .color(exit.success() ? t.mutedForeground() : t.destructive())
              .noWrap();
    };
  }

  /** A quiet button of the bar: a small icon and a muted label. */
  private static Node.Box<Message> quiet(Kit<Message> k, Icon icon, String label, Message press) {
    var t = k.theme();
    return k.item(
            Kit.Size.XS,
            false,
            List.<Node<Message>>of(
                k.icon(icon, 12).color(t.mutedForeground()),
                k.text(label, Type.XS).color(t.mutedForeground()).noWrap()))
        .onPress(press);
  }

  /**
   * The font terminals are drawn in as the settings say: their family or the theme's monospace
   * face, their size or the code size, their weight to the nearest hundred, their line height.
   */
  static Style font(Studio s, Theme t) {
    var p = s.inUse();
    var o = p.options();
    var family = o.text("terminal.font_family");
    int size = o.integer("terminal.font_size");
    var weights = FontWeight.values();
    var weight =
        weights[
            Math.clamp(
                Math.round(o.integer("terminal.font_weight") / 100f) - 1, 0, weights.length - 1)];
    return Style.empty()
        .fontFamily(family.isBlank() ? t.fonts().mono() : family)
        .fontSize(size > 0 ? size : p.viewing().codeSize())
        .fontWeight(weight)
        .lineHeight(o.text("terminal.line_height").equals("comfortable") ? 1.618f : LINE_HEIGHT);
  }

  /**
   * Terminal {@code tab}'s screen where the editor area shows it: the grid, with copy on the same
   * keys as in the panel.
   */
  public static Node<Message> screen(Studio s, Kit<Message> k, TermTab tab) {
    return k.ui()
        .column(grid(s, k, tab))
        .grow(1)
        .background(s.look().terminal().background())
        .onKey("mod-c", new TerminalMessage.Copy(tab.id()))
        .onKey("ctrl-shift-c", new TerminalMessage.Copy(tab.id()));
  }

  /** The tab's screen as a grid in the worn look's terminal colours, taking what the user does. */
  private static Node<Message> grid(Studio s, Kit<Message> k, TermTab tab) {
    var ui = k.ui();
    var t = k.theme();
    var colours = s.look().terminal();
    var o = s.inUse().options();
    var palette =
        palette(colours).contrast(o.integer("terminal.minimum_contrast"), TermCells.Measure.APCA);
    var shape =
        switch (o.text("terminal.cursor_shape")) {
          case "bar" -> Cells.Cursor.Shape.BAR;
          case "underline" -> Cells.Cursor.Shape.UNDERLINE;
          case "hollow" -> Cells.Cursor.Shape.HOLLOW;
          default -> Cells.Cursor.Shape.BLOCK;
        };
    var cells =
        TermCells.composing(
            TermCells.of(
                tab.term().screen(), palette, tab.scroll(), tab.selection(), tab.focused(), shape),
            tab.preedit(),
            palette);
    int id = tab.id();
    var platform = s.commands().platform();
    var keymap = s.commands().keymap();
    boolean meta = s.inUse().options().bool("terminal.option_as_meta");
    return ui.grid(cells)
        .style(
            font(s, t)
                .background(colours.background())
                .padding(Insets.symmetric(t.space(1), t.space(3))))
        .onKey(key -> TerminalRules.key(tab, key, platform, keymap, meta).map(m -> (Message) m))
        .onText(text -> new TerminalMessage.Typed(id, text))
        .onPaste(text -> new TerminalMessage.Pasted(id, text))
        .onResize((columns, rows) -> new TerminalMessage.Sized(id, columns, rows))
        .onMouse(mouse -> Optional.of(new TerminalMessage.Mouse(id, mouse)))
        .onFocus(on -> new TerminalMessage.Focused(id, on))
        .onCompose(text -> new TerminalMessage.Composed(id, text))
        .autofocus()
        .grow(1);
  }

  /** The colours of terminals in a look, keeping its least contrast. */
  static TermCells.Palette palette(TermColors c) {
    return new TermCells.Palette(
        c.foreground(), c.background(), c.ansi(), c.cursor(), c.selection());
  }
}
