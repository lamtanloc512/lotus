package lotus.studio.ui.terminal;

import java.util.ArrayList;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Axis;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.core.vt.TermCells;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.TermColors;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.terminal.TermStatus;
import lotus.studio.domain.terminal.TermTab;
import lotus.studio.domain.terminal.TerminalMessage;
import lotus.studio.domain.terminal.TerminalRules;
import lotus.studio.domain.terminal.Terminals;

/**
 * The terminal panel under the editor, while it is open: an edge that drags its height, a bar of
 * tab pills (a spinner while a task runs, a dot for how it ended or for output not seen), New
 * Terminal and Close, and the shown terminal's screen as a grid that takes keys, typed text,
 * pastes, the mouse and its size. Only the rows in view are drawn, so a frame costs the same
 * however long the scrollback is. Pure view.
 */
public final class TerminalView {

  private TerminalView() {}

  /** The size of a terminal's text. */
  static final float TEXT_SIZE = 13;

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
    for (var tab : p.tabs()) {
      pills.add(pill(k, tab, tab.id() == p.active()).key("terminal-" + tab.id()));
    }
    var bar =
        ui.row(
                ui.row(pills).gap(t.space(1)).align(Align.CENTER).grow(1).scrollX(),
                k.iconButton(
                    Icons.PLUS,
                    (Message) new TerminalMessage.NewShell(),
                    Kit.Size.XS,
                    "New Terminal"),
                note(k, shown.get()),
                k.iconButton(
                    Icons.X, (Message) new TerminalMessage.Toggle(), Kit.Size.XS, "Hide (⌃`)"))
            .gap(t.space(2))
            .align(Align.CENTER)
            .padding(Insets.symmetric(t.space(1), t.space(2)));
    var edge = ui.row().height(t.space(1)).onDrag(Axis.COLUMN, d -> new TerminalMessage.Resize(d));
    return Optional.of(
        ui.column(edge, k.separator(), bar, grid(s, k, shown.get()))
            .height(p.height())
            .shrinkTo(Terminals.MIN)
            .background(t.background()));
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
        .onMiddlePress(new TerminalMessage.Close(tab.id()));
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
              k.button(
                      tab.scroll() + " lines back",
                      (Message) new TerminalMessage.Scroll(tab.id(), -tab.scroll()),
                      Kit.Variant.GHOST,
                      Kit.Size.XS)
                  .key("back"));
        }
        if (!tab.shell()) {
          parts.add(
              k.button(
                      "Stop",
                      (Message) new TerminalMessage.Stop(tab.id()),
                      Kit.Variant.GHOST,
                      Kit.Size.XS)
                  .key("stop"));
        }
        yield ui.row(parts).gap(t.space(2)).align(Align.CENTER);
      }
      case TermStatus.Ended(var exit) ->
          k.text(TerminalRules.ended(exit), Type.XS)
              .color(exit.success() ? t.mutedForeground() : t.destructive())
              .noWrap();
    };
  }

  /** The tab's screen as a grid in the worn look's terminal colours, taking what the user does. */
  private static Node<Message> grid(Studio s, Kit<Message> k, TermTab tab) {
    var ui = k.ui();
    var t = k.theme();
    var colours = s.look().terminal();
    var palette = palette(colours);
    var cells =
        TermCells.composing(
            TermCells.of(
                tab.term().screen(), palette, tab.scroll(), Optional.empty(), tab.focused()),
            tab.preedit(),
            palette);
    int id = tab.id();
    var platform = s.commands().platform();
    var keymap = s.commands().keymap();
    return ui.grid(cells)
        .style(
            Style.empty()
                .fontFamily(t.fonts().mono())
                .fontSize(TEXT_SIZE)
                .background(colours.background())
                .padding(Insets.symmetric(t.space(1), t.space(3))))
        .onKey(key -> TerminalRules.key(tab, key, platform, keymap).map(m -> (Message) m))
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
