package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;

/**
 * The Editor view's activity bar: a column of icons at the window's left edge, one per page of the
 * sidebar (Files, Git with the number of changes, Search, Outline), and Settings at its foot. It
 * stays while the sidebar is closed; pressing the page that shows closes the sidebar, another page
 * opens it there ({@link StatusBar.Page}). A page added to the sidebar gets its icon here. A view
 * only.
 */
final class ActivityBar {

  private ActivityBar() {}

  /** The bar's width: an icon, its square, and the room around it. */
  static final float WIDTH = 44;

  /** A page of the sidebar: its icon, and the name its key goes by. */
  record Item(Workspace.Page page, Icon icon, String name) {}

  /** The pages, top to bottom. */
  static final List<Item> ITEMS =
      List.of(
          new Item(Workspace.Page.FILES, Icons.FOLDER, "Files"),
          new Item(Workspace.Page.GIT, Icons.GIT_BRANCH, "Git"),
          new Item(Workspace.Page.SEARCH, Icons.SEARCH, "Search"),
          new Item(Workspace.Page.OUTLINE, Icons.LIST_TREE, "Outline"));

  static Node.Box<Pad.Msg> view(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var shown = m.sidebar() ? Workspace.page(m) : null;
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    for (var item : ITEMS) {
      int count = item.page() == Workspace.Page.GIT ? changes(m) : 0;
      rows.add(
          button(k, item.icon(), item.page() == shown, new StatusBar.Page(item.page()), count)
              .key(item.name()));
    }
    rows.add(ui.spacer().key("space"));
    rows.add(
        button(k, Icons.SETTINGS, false, new Settings.Show(Settings.Section.MODEL), 0)
            .key("Settings"));
    return ui.column(rows)
        .gap(t.space(1))
        .align(Align.CENTER)
        .width(WIDTH)
        .padding(Insets.of(t.space(1), 0, t.space(2), 0))
        .access(lotus.api.Access.of(lotus.api.Role.TOOLBAR).label("Activity bar"));
  }

  /** How many files the git page lists: what its icon's badge says. */
  static int changes(Pad.Model m) {
    return m.projects()
        .changes()
        .repo()
        .map(r ->
            (int)
                r.status().entries().stream()
                    .filter(e -> !(e instanceof lotus.git.Git.Ignored))
                    .count())
        .orElse(0);
  }

  private static Node.Box<Pad.Msg> button(
      Kit<Pad.Msg> k, Icon icon, boolean on, Pad.Msg press, int count) {
    var ui = k.ui();
    var t = k.theme();
    float side = 34;
    var glyph =
        ui.row(
                ui.spacer(),
                k.icon(icon, 20).color(on ? t.selectedForeground() : t.mutedForeground()),
                ui.spacer())
            .align(Align.CENTER)
            .width(side)
            .height(side);
    Node.Box<Pad.Msg> face = glyph;
    if (count > 0) {
      var label = count > 99 ? "99+" : String.valueOf(count);
      var badge =
          ui.row(
                  k.text(label, lotus.kit.Type.XS)
                      .fontSize(9)
                      .color(t.primaryForeground())
                      .maxLines(1))
              .padding(Insets.symmetric(0, 3))
              .height(13)
              .radius(7)
              .align(Align.CENTER)
              .background(t.primary());
      face =
          ui.stack(
              glyph,
              ui.column(ui.spacer(), ui.row(ui.spacer(), badge))
                  .width(side)
                  .height(side)
                  .padding(Insets.of(0, 1, 2, 0))
                  .passThrough(true));
    }
    var item =
        k.item(Kit.Size.SM, on, List.of(face))
            .width(side)
            .height(side)
            .padding(Insets.all(0))
            .onPress(press);
    return k.tips().apply(press).map(item::tooltip).orElse(item);
  }
}
