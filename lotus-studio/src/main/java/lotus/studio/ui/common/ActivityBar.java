package lotus.studio.ui.common;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Access;
import lotus.api.Align;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Role;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.git.GitPageMessage;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * The activity bar: a column of icons at the window's left edge on the window's own colour, one per
 * page of the sidebar (Files, Git with the number of changes, Search, Outline), and Settings at its
 * foot; the page shown is marked, and a press shows another. A page added to the sidebar gets its
 * icon here. Pure view, but for the last bar it remembers: the same theme, page and number of
 * changes give the same node, so a frame that changes none of them lays nothing out again.
 */
public final class ActivityBar {

  private ActivityBar() {}

  /** The bar's width: an icon, its square, and the room around it. */
  public static final float WIDTH = 44;

  /** The page of the sidebar shown in {@code s}. */
  public enum Page {
    FILES,
    SEARCH,
    GIT,
    OUTLINE
  }

  /**
   * Which page {@code s} shows: the Outline page, else the Git page, else the Search page, else the
   * files.
   */
  public static Page shown(Studio s) {
    if (s.outlinePage().shown()) {
      return Page.OUTLINE;
    }
    return s.git().page().shown()
        ? Page.GIT
        : s.find().project().shown() ? Page.SEARCH : Page.FILES;
  }

  private record Drawn(Theme theme, Page page, int changes, Node.Box<Message> bar) {}

  private static volatile Drawn last;

  /** The bar for {@code s}. */
  public static Node.Box<Message> view(Studio s, Kit<Message> k) {
    var page = shown(s);
    int changes = s.git().repo().map(r -> r.changes()).orElse(0);
    var d = last;
    if (d != null && d.theme() == k.theme() && d.page() == page && d.changes() == changes) {
      return d.bar();
    }
    var bar = bar(k, page, changes);
    last = new Drawn(k.theme(), page, changes, bar);
    return bar;
  }

  private static Node.Box<Message> bar(Kit<Message> k, Page page, int changes) {
    var ui = k.ui();
    var t = k.theme();
    var rows = new ArrayList<Node.Keyed<Message>>();
    rows.add(
        button(k, Icons.FOLDER, page == Page.FILES, new GitPageMessage.Show(false), 0, "Files")
            .key("files"));
    rows.add(
        button(k, Icons.GIT_BRANCH, page == Page.GIT, new GitPageMessage.Show(true), changes, "Git")
            .key("git"));
    rows.add(
        button(k, Icons.SEARCH, page == Page.SEARCH, new ProjectSearchMessage.Show(), 0, "Search")
            .key("search"));
    rows.add(
        button(k, Icons.LIST_TREE, page == Page.OUTLINE, new OutlineMessage.Show(), 0, "Outline")
            .key("outline"));
    rows.add(ui.spacer().key("space"));
    rows.add(
        button(k, Icons.SETTINGS, false, new SettingsMessage.Show(), 0, "Settings")
            .key("Settings"));
    return ui.column(rows)
        .gap(t.space(1))
        .align(Align.CENTER)
        .width(WIDTH)
        .padding(Insets.of(t.space(1), 0, t.space(2), 0))
        .access(Access.of(Role.TOOLBAR).label("Activity bar"));
  }

  private static Node.Box<Message> button(
      Kit<Message> k, Icon icon, boolean on, Message press, int count, String name) {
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
    Node.Box<Message> face = glyph;
    if (count > 0) {
      var label = count > 99 ? "99+" : String.valueOf(count);
      var badge =
          ui.row(k.text(label, Type.XS).fontSize(9).color(t.primaryForeground()).maxLines(1))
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
    return k.item(Kit.Size.SM, on, List.of(face))
        .width(side)
        .height(side)
        .padding(Insets.all(0))
        .onPress(press)
        .tooltip(name)
        .access(Access.of(Role.BUTTON).label(name).selected(on));
  }
}
