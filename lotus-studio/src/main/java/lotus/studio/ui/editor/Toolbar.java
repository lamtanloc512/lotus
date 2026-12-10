package lotus.studio.ui.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.commands.Command;
import lotus.studio.domain.commands.CommandsMessage;
import lotus.studio.domain.commands.StudioCommands;
import lotus.studio.domain.editor.Crumbs;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.OutlineRules;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.markdown.PreviewRules;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.ui.lsp.SymbolsView;

/**
 * The bar above each editor: its breadcrumbs (the project's folders down to the file, the file's
 * name, then the symbols the caret is in, outermost first, as {@link OutlineRules#path} reads them
 * from the outline) and its quick actions (the preview of a Markdown file, Find, Inline Assist, the
 * Selection menu and the Editor Controls menu). A folder's segment shows that entry in the folder
 * panel, the file's name and the caret's symbols open the file's symbols (⇧⌘O), and a right-click
 * copies the file's path. Inline Assist and the Selection menu open the command palette, and Editor
 * Controls the Settings page, until they have their own. What a pane that is not focused sends goes
 * through {@code via}, which focuses it first. Pure view.
 *
 * <p>Cost: the segments are the file's path, and the caret's symbols one walk over the outline;
 * neither reads the text.
 */
public final class Toolbar {

  private Toolbar() {}

  /** The bar above {@code d}'s editor in a pane, {@code focused} or not. */
  public static Node<Message> view(
      Studio s, Tab.Doc d, boolean focused, UnaryOperator<Message> via, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var o = s.inUse().options();
    boolean crumbs = o.bool("toolbar.breadcrumbs");
    boolean actions = o.bool("toolbar.quick_actions");
    if (!crumbs && !actions) {
      return ui.row();
    }
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add((crumbs ? breadcrumbs(s, d, via, k) : ui.row().grow(1)).key("crumbs"));
    if (actions) {
      if (PreviewRules.markdown(d)) {
        parts.add(
            k.iconButton(
                    Icons.EYE,
                    via.apply(new PreviewMessage.Open()),
                    Kit.Size.XS,
                    "Open Preview to the Side")
                .key("preview"));
      }
      boolean finding = focused && s.find().bar().open();
      var find =
          k.iconButton(
              Icons.SEARCH,
              via.apply(finding ? new FindMessage.Close() : new FindMessage.Show(false)),
              Kit.Size.XS,
              "Find");
      parts.add((finding ? find.background(t.selected()) : find).key("find"));
      parts.add(
          k.iconButton(
                  Icons.SPARKLES,
                  via.apply(new CommandsMessage.Show()),
                  Kit.Size.XS,
                  "Inline Assist")
              .key("assist"));
      if (o.bool("toolbar.selections_menu")) {
        parts.add(
            k.iconMenuButton(
                    Icons.TEXT_CURSOR,
                    at -> via.apply(new CommandsMessage.Show()),
                    Kit.Size.XS,
                    "Selection Menu")
                .key("selection"));
      }
      parts.add(
          k.iconMenuButton(
                  Icons.SLIDERS_HORIZONTAL,
                  at -> via.apply(new SettingsMessage.Show()),
                  Kit.Size.XS,
                  "Editor Controls")
              .key("controls"));
    }
    var page = s.syntax().background().orElse(t.background());
    return ui.row(parts)
        .gap(t.space(1))
        .align(Align.CENTER)
        .background(page)
        .padding(Insets.symmetric(t.space(1), t.space(3)));
  }

  private static Node.Box<Message> breadcrumbs(
      Studio s, Tab.Doc d, UnaryOperator<Message> via, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    var file = d.file();
    var root = s.folder().root();
    var segments = Crumbs.segments(root, file);
    int n = segments.size();
    for (int i = 0; i < n; i++) {
      var seg = segments.get(i);
      var chosen = i + 1 < n ? segments.get(i + 1).folder() : file;
      var label = k.text(seg.label(), Type.SM).color(t.mutedForeground()).maxLines(1).noWrap();
      parts.add(
          ui.row(
                  crumb(k, label, at -> via.apply(new PanelMessage.RevealInPanel(chosen)))
                      .tooltip(seg.folder().toString()),
                  after(k))
              .gap(t.space(0.5f))
              .align(Align.CENTER)
              .giveUp(3 + n - i)
              .clip()
              .key("folder-" + i));
    }
    var symbols = s.lsp().outline().symbols(file);
    var path =
        symbols.isEmpty()
            ? List.<Lsp.Symbol>of()
            : OutlineRules.path(symbols, Lsp.pos(d.text(), d.caret().index()));
    var copy =
        (Message)
            new PanelMessage.Copy(
                root.filter(file::startsWith).map(r -> r.relativize(file)).orElse(file).toString());
    var outline =
        StudioCommands.label(
                s.commands().keymap(), Command.Id.of("go.symbol-in-file"), s.commands().platform())
            .map(keys -> "Show Symbol Outline  " + keys)
            .orElse("Show Symbol Outline");
    Function<Anchor, Message> list = at -> via.apply(new LspMessage.Symbols(false));
    var name = k.text(d.name(), Type.SM).color(t.foreground()).maxLines(1).noWrap();
    parts.add(crumb(k, name, list).tooltip(outline + " · Right-Click to Copy Path").key("path"));
    for (int i = 0; i < path.size(); i++) {
      var sym = path.get(i);
      parts.add(after(k).key("after-" + i));
      var label =
          k.text(sym.name(), Type.SM).color(SymbolsView.color(sym.kind(), t)).maxLines(1).noWrap();
      parts.add(crumb(k, label, list).giveUp(2).clip().key("symbol-" + i));
    }
    var row =
        ui.row(parts).gap(t.space(0.5f)).align(Align.CENTER).onContextMenu(at -> via.apply(copy));
    return ui.row(row, ui.spacer()).grow(1).width(0);
  }

  /** One segment of the breadcrumbs: {@code label}, which a press acts on. */
  private static Node.Box<Message> crumb(
      Kit<Message> k, Node<Message> label, Function<Anchor, Message> press) {
    var t = k.theme();
    return k.ui()
        .row(label)
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(0.5f), t.space(1)))
        .radius(t.radius())
        .hover(Style.empty().background(k.hover()))
        .onPressAt(press);
  }

  private static Node.Text<Message> after(Kit<Message> k) {
    return k.text("›", Type.SM).color(k.theme().mutedForeground()).noWrap();
  }
}
