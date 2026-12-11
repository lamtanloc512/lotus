package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.pad.Pad.Model;
import lotus.pad.Pad.Msg;
import lotus.pad.lsp.Lsp;

/**
 * The bar above each editor: its breadcrumbs (the file's path, then the symbols the caret is in,
 * outermost first, as {@link Outline#path} reads them) and its quick actions (the preview of a
 * Markdown file, Find, Inline Assist, the {@link Menus.Selection} menu and the {@link
 * Menus.Controls} menu). Each breadcrumb is pressed on its own: a folder lists its entries, the
 * file's name and the caret's symbols list the file's symbols ({@link Crumbs}); a right-click
 * copies the path. The settings {@link #BREADCRUMBS}, {@link #QUICK_ACTIONS} and {@link
 * #SELECTIONS_MENU} hide its parts; with nothing to show it is an empty row, so the editor under it
 * keeps its place in the tree. Pure.
 *
 * <p>The menus list only what Lotuspad does; Editor Controls' rows are settings, each checked when
 * on, and a press sets it the other way ({@link Settings.Set}), so the menu, the Settings page and
 * {@code settings.json} agree.
 */
final class Toolbar {

  private Toolbar() {}

  static final String BREADCRUMBS = "toolbar.breadcrumbs";
  static final String QUICK_ACTIONS = "toolbar.quick_actions";
  static final String SELECTIONS_MENU = "toolbar.selections_menu";

  /** Whether the editors show breadcrumbs: the outline is then read for the shown file. */
  static boolean crumbs(Model m) {
    return m.prefs().options().bool(BREADCRUMBS);
  }

  /**
   * The bar above document {@code d}'s editor in pane {@code leaf}; what a pane that is not {@code
   * focused} sends focuses it first ({@link Panes.In}).
   */
  static Node<Msg> view(Model m, Pad.Doc d, int leaf, boolean focused, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var o = m.prefs().options();
    boolean crumbs = crumbs(m);
    boolean actions = o.bool(QUICK_ACTIONS);
    if (!crumbs && !actions) {
      return ui.row();
    }
    UnaryOperator<Msg> via = msg -> focused ? msg : new Panes.In(leaf, msg);
    var parts = new ArrayList<Node.Keyed<Msg>>();
    parts.add((crumbs ? breadcrumbs(m, d, via, k) : ui.row().grow(1)).key("crumbs"));
    if (actions) {
      if (MdPreview.markdown(d)) {
        parts.add(
            k.iconButton(
                    Icons.EYE,
                    via.apply(new MdPreview.Open(true)),
                    Kit.Size.XS,
                    "Open Preview to the Side")
                .key("preview"));
      }
      boolean finding = focused && m.panel() == Pad.Panel.FIND;
      var find =
          k.iconButton(
              Icons.SEARCH,
              via.apply(finding ? new Pad.PanelClose() : new Pad.FindShow()),
              Kit.Size.XS,
              "Find");
      parts.add((finding ? find.background(t.selected()) : find).key("find"));
      if (d.path().isPresent()) {
        parts.add(
            k.iconButton(
                    Icons.SPARKLES, via.apply(new InlineEdit.Show()), Kit.Size.XS, "Inline Assist")
                .key("assist"));
      }
      if (o.bool(SELECTIONS_MENU)) {
        parts.add(
            k.iconMenuButton(
                    Icons.TEXT_CURSOR,
                    at -> via.apply(new Menus.ShowMenu(new Menus.Selection(), at)),
                    Kit.Size.XS,
                    "Selection Menu")
                .key("selection"));
      }
      parts.add(
          k.iconMenuButton(
                  Icons.SLIDERS_HORIZONTAL,
                  at -> via.apply(new Menus.ShowMenu(new Menus.Controls(), at)),
                  Kit.Size.XS,
                  "Editor Controls")
              .key("controls"));
    }
    var page = m.colours(t).background().orElse(t.background());
    return ui.row(parts)
        .gap(t.space(1))
        .align(Align.CENTER)
        .background(page)
        .padding(Insets.symmetric(t.space(1), t.space(3)));
  }

  /**
   * Where document {@code d} is: the project's folder name and the path in it, else its whole path
   * or its name.
   */
  static String place(Model m, Pad.Doc d) {
    return d.path()
        .map(p ->
            p.startsWith(m.root()) && m.root().getFileName() != null
                ? m.root().getFileName().resolve(m.root().relativize(p)).toString()
                : p.toString())
        .orElse(d.name());
  }

  private static Node.Box<Msg> breadcrumbs(Model m, Pad.Doc d, UnaryOperator<Msg> via, Kit<Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Msg>>();
    var file = d.path();
    if (file.isPresent()) {
      var segments = Crumbs.segments(m.root(), file.get());
      int n = segments.size();
      for (int i = 0; i < n; i++) {
        var s = segments.get(i);
        var chosen = i + 1 < n ? segments.get(i + 1).folder() : file.get();
        var label = k.text(s.label(), Type.SM).color(t.mutedForeground()).maxLines(1).noWrap();
        parts.add(
            ui.row(
                    crumb(k, label, at -> via.apply(new Crumbs.ShowFolder(s.folder(), chosen, at)))
                        .tooltip(s.folder().toString()),
                    after(k))
                .gap(t.space(0.5f))
                .align(Align.CENTER)
                .giveUp(3 + n - i)
                .clip()
                .key("folder-" + i));
      }
    }
    var symbols = Outline.state(m).symbols(d.id());
    var path =
        symbols.isEmpty()
            ? List.<Lsp.Symbol>of()
            : Outline.path(symbols, Lsp.pos(d.text(), d.caret().index()));
    var copy = file.map(p -> (Msg) new Menus.Copy(m.root().relativize(p).toString()));
    var outline =
        PadCommands.keyLabel("go.symbol-in-file", m.keymap(), Platform.current())
            .map(keys -> "Show Symbol Outline  " + keys)
            .orElse("Show Symbol Outline");
    var name = k.text(d.name(), Type.SM).color(t.foreground()).maxLines(1).noWrap();
    Function<Optional<Lsp.Symbol>, Function<Anchor, Msg>> list =
        chosen ->
            at ->
                via.apply(
                    symbols.isEmpty()
                        ? new Symbols.ShowInFile()
                        : new Menus.ShowMenu(new Menus.CrumbSymbols(d.id(), chosen), at));
    parts.add(
        crumb(k, name, list.apply(path.isEmpty() ? Optional.empty() : Optional.of(path.getLast())))
            .tooltip(copy.isPresent() ? outline + " · Right-Click to Copy Path" : outline)
            .key("path"));
    for (int i = 0; i < path.size(); i++) {
      var s = path.get(i);
      parts.add(after(k).key("after-" + i));
      var label = k.text(s.name(), Type.SM).color(Symbols.color(s.kind(), t)).maxLines(1).noWrap();
      parts.add(crumb(k, label, list.apply(Optional.of(s))).giveUp(2).clip().key("symbol-" + i));
    }
    var row = ui.row(parts).gap(t.space(0.5f)).align(Align.CENTER);
    if (copy.isPresent()) {
      row = row.onContextMenu(_ -> via.apply(copy.get()));
    }
    return ui.row(row, ui.spacer()).grow(1).width(0);
  }

  /** One segment of the breadcrumbs: {@code label}, which a press opens a list beside. */
  private static Node.Box<Msg> crumb(Kit<Msg> k, Node<Msg> label, Function<Anchor, Msg> press) {
    var t = k.theme();
    return k.ui()
        .row(label)
        .align(Align.CENTER)
        .padding(Insets.symmetric(t.space(0.5f), t.space(1)))
        .radius(t.radius())
        .hover(Style.empty().background(k.hover()))
        .onPressAt(press);
  }

  private static Node.Text<Msg> after(Kit<Msg> k) {
    return k.text("\u203a", Type.SM).color(k.theme().mutedForeground()).noWrap();
  }

  /**
   * The Selection menu: selections and carets, the agent, places to go, problems, changes, lines.
   */
  static List<MenuEntry<Msg>> selection(Model m) {
    var out = new ArrayList<MenuEntry<Msg>>();
    out.add(Menus.registered(m, "edit.select-all", "Select All"));
    out.add(Menus.registered(m, "edit.add-next-match", "Select Next Occurrence"));
    out.add(Menus.registered(m, "edit.select-all-matches", "Select All Occurrences"));
    out.add(Menus.registered(m, "edit.select-line", "Select Line"));
    out.add(Menus.registered(m, "edit.expand-selection", "Expand Selection"));
    out.add(Menus.registered(m, "edit.shrink-selection", "Shrink Selection"));
    out.add(Menus.registered(m, "edit.add-caret-above", "Add Cursor Above"));
    out.add(Menus.registered(m, "edit.add-caret-below", "Add Cursor Below"));
    out.add(MenuEntry.separator());
    out.add(Menus.registered(m, "agent.add-selection", "Add to Agent Thread"));
    out.add(MenuEntry.separator());
    out.add(Menus.registered(m, "go.symbol-in-file", "Go to Symbol"));
    out.add(Menus.registered(m, "go.line", "Go to Line/Column"));
    out.add(MenuEntry.separator());
    out.add(Menus.registered(m, "code.next-problem", "Next Problem"));
    out.add(Menus.registered(m, "code.previous-problem", "Previous Problem"));
    out.add(MenuEntry.separator());
    out.add(Menus.registered(m, "code.next-change", "Next Hunk"));
    out.add(Menus.registered(m, "code.previous-change", "Previous Hunk"));
    out.add(MenuEntry.separator());
    out.add(Menus.registered(m, "edit.move-line-up", "Move Line Up"));
    out.add(Menus.registered(m, "edit.move-line-down", "Move Line Down"));
    out.add(Menus.registered(m, "edit.duplicate-line-down", "Duplicate Selection"));
    return out;
  }

  /** Editor Controls: what the editors show, by setting, in Zed's groups. */
  static List<MenuEntry<Msg>> controls(Model m) {
    var out = new ArrayList<MenuEntry<Msg>>();
    out.add(flag(m, "Inlay Hints", "inlay_hints.enabled"));
    out.add(flag(m, "Semantic Highlights", "semantic_tokens.enabled"));
    out.add(toggle(m, "Minimap", "minimap.show", "always", "never"));
    out.add(flag(m, "Edit Predictions", "show_edit_predictions"));
    out.add(MenuEntry.separator());
    var diagnostics = toggle(m, "Diagnostics", "diagnostics_max_severity", "all", "off");
    out.add(diagnostics);
    out.add(
        flag(m, "Inline Diagnostics", "diagnostics.inline.enabled").enabled(diagnostics.checked()));
    out.add(MenuEntry.separator());
    out.add(flag(m, "Line Numbers", "gutter.line_numbers"));
    out.add(flag(m, "Selection Menu", SELECTIONS_MENU));
    out.add(flag(m, "Auto Signature Help", "auto_signature_help"));
    out.add(MenuEntry.separator());
    out.add(flag(m, "Inline Git Blame", "git.inline_blame.enabled"));
    return out;
  }

  private static MenuEntry.Item<Msg> flag(Model m, String label, String key) {
    return toggle(m, label, key, "true", "false");
  }

  /**
   * Setting {@code key}'s row: checked unless it is {@code off}; a press sets it to {@code off}, or
   * to {@code on}.
   */
  private static MenuEntry.Item<Msg> toggle(
      Model m, String label, String key, String on, String off) {
    var setting =
        SettingsCatalog.find(key)
            .orElseThrow(() -> new IllegalArgumentException("no setting " + key));
    boolean lit = !setting.value(m.prefs()).equals(off);
    return MenuEntry.<Msg>item(label, new Settings.Set(key, lit ? off : on)).checked(lit);
  }
}
