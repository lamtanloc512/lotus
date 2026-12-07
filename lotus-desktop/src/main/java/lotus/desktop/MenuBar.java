package lotus.desktop;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Keystroke;
import lotus.api.Menu;
import lotus.api.Platform;

/**
 * The macOS menu bar as data: what {@link MacApp} builds, in order. Pure: the application menu with
 * its fixed system items, the program's own menus, and the Window menu.
 */
final class MenuBar {

  private MenuBar() {}

  /** One menu of the bar. */
  record Submenu(String title, List<Entry> entries) {}

  /** An item of a menu. */
  sealed interface Entry {}

  record Separator() implements Entry {}

  /** An item AppKit answers itself: {@code action} goes to the responder chain. */
  record System(String title, String action, String key, long mask) implements Entry {}

  /** An item that presses {@code keystroke} in the program. */
  record Press(String title, Keystroke keystroke) implements Entry {}

  /**
   * The bar for an app called {@code appName} with {@code menus} between the application and Window
   * menus.
   */
  static List<Submenu> of(String appName, List<Menu> menus) {
    var bar = new ArrayList<Submenu>();
    bar.add(
        new Submenu(
            appName,
            List.of(
                new System("About " + appName, "orderFrontStandardAboutPanel:", "", 0),
                new Separator(),
                new Press(
                    "Settings…", Keystroke.parse("mod-comma", Platform.MAC)), // the app binds ⌘,
                new Separator(),
                new System("Hide " + appName, "hide:", "h", KeyEquivalent.COMMAND),
                new System(
                    "Hide Others",
                    "hideOtherApplications:",
                    "h",
                    KeyEquivalent.COMMAND | KeyEquivalent.OPTION),
                new System("Show All", "unhideAllApplications:", "", 0),
                new Separator(),
                new Press("Quit " + appName, Keystroke.parse("mod-q", Platform.MAC)))));
    for (var m : menus) {
      var entries = new ArrayList<Entry>();
      for (var item : m.items()) {
        entries.add(
            switch (item) {
              case Menu.Separator() -> new Separator();
              case Menu.Command(var label, var keystroke) ->
                  new Press(label, Keystroke.parse(keystroke, Platform.MAC));
            });
      }
      bar.add(new Submenu(m.title(), List.copyOf(entries)));
    }
    bar.add(
        new Submenu(
            "Window",
            List.of(
                new System("Minimize", "performMiniaturize:", "m", KeyEquivalent.COMMAND),
                new System("Zoom", "performZoom:", "", 0),
                new Separator(),
                new System("Bring All to Front", "arrangeInFront:", "", 0))));
    return List.copyOf(bar);
  }
}
