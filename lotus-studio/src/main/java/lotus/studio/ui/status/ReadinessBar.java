package lotus.studio.ui.status;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.Runtimes;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
import lotus.studio.domain.runtime.Readiness;
import lotus.studio.domain.runtime.RuntimeMessage;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * Whether the open folder is ready to build (ADR 0132): in the status bar, a red dot and "Not
 * ready" while it needs something, else the JDK a Java project uses; in the folder panel's title
 * row, the same red mark. Either opens the menu of what it needs, each with its fix, and the JDKs
 * to choose from.
 */
public final class ReadinessBar {

  private ReadinessBar() {}

  /** The rank at which the item gives up its width. */
  static final int RANK = 6;

  /** Adds the folder's item to the bar's {@code row}: what it needs, else its JDK, else nothing. */
  static void items(Studio s, Kit<Message> k, List<Node.Keyed<Message>> row) {
    var needs = Readiness.of(s);
    if (!needs.isEmpty()) {
      row.add(StatusBarView.rank(notReady(k, needs.size()), RANK).key("readiness"));
      return;
    }
    var r = s.folder().facts().runtimes();
    if (r.java()) {
      var t = k.theme();
      var label = r.inUse(Readiness.javaHome(s)).map(j -> "JDK " + j.feature()).orElse("JDK");
      row.add(
          StatusBarView.rank(
                  StatusBarView.quiet(k, k.text(label, Type.XS).color(t.mutedForeground()).noWrap())
                      .onPressAt(ReadinessBar::open)
                      .tooltip("The JDK this project builds with"),
                  RANK)
              .key("readiness"));
    }
  }

  /**
   * The folder panel's mark where room is short: the red dot alone, saying how many things the
   * folder needs when the pointer rests on it, and pressed for the same menu.
   */
  public static Optional<Node<Message>> dot(Studio s, Kit<Message> k) {
    var needs = Readiness.of(s);
    if (needs.isEmpty()) {
      return Optional.empty();
    }
    var t = k.theme();
    var said = needs.size() == 1 ? "Not ready" : "Not ready (" + needs.size() + ")";
    return Optional.of(
        k.quiet(
                k.ui()
                    .row(k.tabDot(t.destructive()))
                    .align(Align.CENTER)
                    .height(t.space(5))
                    .radius(t.radiusSm())
                    .padding(Insets.symmetric(0, t.space(1.5f))))
            .onPressAt(ReadinessBar::open)
            .tooltip(said + ": the project is not ready to build")
            .access(lotus.api.Access.of(lotus.api.Role.BUTTON).label(said)));
  }

  private static Node.Box<Message> notReady(Kit<Message> k, int count) {
    var t = k.theme();
    var keyed = new ArrayList<Node.Keyed<Message>>();
    keyed.add(k.tabDot(t.destructive()).key(0));
    keyed.add(
        k.text(count == 1 ? "Not ready" : "Not ready (" + count + ")", Type.XS)
            .color(t.destructive())
            .noWrap()
            .key(1));
    return k.quiet(
            k.ui()
                .row(keyed)
                .gap(t.space(1))
                .align(Align.CENTER)
                .height(t.space(5))
                .radius(t.radiusSm())
                .padding(Insets.symmetric(0, t.space(1.5f))))
        .onPressAt(ReadinessBar::open)
        .tooltip("The project is not ready to build");
  }

  private static Message open(lotus.api.Anchor at) {
    return new MenuMessage.Show(new ContextMenu.Readiness(), at);
  }

  /**
   * The menu's rows: what the folder needs, each running its fix; then the JDKs to build with, the
   * one in use checked; then the project's settings file.
   */
  public static List<MenuEntry<Message>> entries(Studio s) {
    var out = new ArrayList<MenuEntry<Message>>();
    var needs = Readiness.of(s);
    if (!needs.isEmpty()) {
      out.add(MenuEntry.header("Not ready to build"));
      for (var need : needs) {
        var item =
            MenuEntry.<Message>item(need.text(), new RuntimeMessage.Fix(need)).icon(Icons.WARNING);
        out.add(
            need.fix()
                .map(line -> item.detail("Run " + line))
                .orElseGet(() -> item.detail("Choose a JDK below").enabled(false)));
      }
      out.add(MenuEntry.separator());
    }
    var r = s.folder().facts().runtimes();
    var home = Readiness.javaHome(s);
    var required = r.highest();
    out.add(
        MenuEntry.header(
            required.isPresent()
                ? "JDK for this project (needs " + required.getAsInt() + ")"
                : "JDK for this project"));
    if (!r.read()) {
      out.add(
          MenuEntry.<Message>item("Looking for JDKs…", new RuntimeMessage.Choose(home))
              .enabled(false));
    } else {
      var fallback = r.inUse("");
      out.add(
          MenuEntry.<Message>item("Default", new RuntimeMessage.Choose(""))
              .detail(fallback.map(Runtimes.Installed::label).orElse("None found"))
              .checked(home.isEmpty()));
      var used = r.inUse(home);
      var newest =
          r.jdks().stream()
              .sorted(Comparator.comparingInt(Runtimes.Installed::feature).reversed())
              .toList();
      for (var j : newest) {
        boolean old = required.isPresent() && j.feature() < required.getAsInt();
        out.add(
            MenuEntry.<Message>item(
                    j.label() + (old ? " · too old" : ""),
                    new RuntimeMessage.Choose(j.home().toString()))
                .detail(j.home().toString())
                .checked(!home.isEmpty() && used.map(u -> u.equals(j)).orElse(false)));
      }
      if (!home.isEmpty() && used.isEmpty()) {
        out.add(
            MenuEntry.<Message>item(home + " · not found", new RuntimeMessage.Choose(home))
                .checked(true)
                .enabled(false));
      }
      if (r.jdks().isEmpty()) {
        out.add(
            MenuEntry.<Message>item("No JDK found on this machine", new RuntimeMessage.Choose(""))
                .enabled(false));
      }
    }
    out.add(MenuEntry.separator());
    out.add(
        MenuEntry.<Message>item("Project Settings…", new SettingsMessage.EditProject())
            .icon(Icons.SETTINGS));
    return out;
  }
}
