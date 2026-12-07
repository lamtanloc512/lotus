package lotus.desktop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Keystroke;
import lotus.api.Menu;
import lotus.api.Platform;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Size;

class MenuBarTest {

  private static final List<Menu> MENUS =
      List.of(
          Menu.of(
              "File", Menu.item("Save", "mod-s"), Menu.separator(), Menu.item("Close", "mod-w")),
          Menu.of("Edit", Menu.item("Undo", "mod-z")));

  private static List<String> titles(List<MenuBar.Entry> entries) {
    return entries.stream()
        .map(e ->
            switch (e) {
              case MenuBar.Separator() -> "-";
              case MenuBar.System(var t, var _, var _, var _) -> t;
              case MenuBar.Press(var t, var _) -> t;
            })
        .toList();
  }

  @Example
  void theApplicationMenuKeepsAboutSettingsHideHideOthersShowAllAndQuit() {
    var app = MenuBar.of("Lotuspad", MENUS).getFirst();
    assertThat(app.title()).isEqualTo("Lotuspad");
    assertThat(titles(app.entries()))
        .containsExactly(
            "About Lotuspad",
            "-",
            "Settings…",
            "-",
            "Hide Lotuspad",
            "Hide Others",
            "Show All",
            "-",
            "Quit Lotuspad");
  }

  @Example
  void theBarIsTheApplicationMenuThenTheProgramsMenusThenWindow() {
    var bar = MenuBar.of("Lotuspad", MENUS);
    assertThat(bar.stream().map(MenuBar.Submenu::title))
        .containsExactly("Lotuspad", "File", "Edit", "Window");
    assertThat(titles(bar.get(1).entries())).containsExactly("Save", "-", "Close");
  }

  @Example
  void settingsAndQuitPressTheKeystrokesTheProgramBinds() {
    var app = MenuBar.of("Lotuspad", List.of()).getFirst().entries();
    assertThat(app)
        .contains(
            new MenuBar.Press("Settings…", Keystroke.parse("mod-comma", Platform.MAC)),
            new MenuBar.Press("Quit Lotuspad", Keystroke.parse("mod-q", Platform.MAC)));
  }

  @Property
  void everyProgramMenuAppearsInOrderBetweenTheApplicationAndWindowMenus(
      @ForAll @Size(max = 6)
          List<
                  @net.jqwik.api.constraints.AlphaChars
                  @net.jqwik.api.constraints.StringLength(min = 1, max = 8) String>
              names) {
    var menus = names.stream().map(n -> Menu.of(n, Menu.item("Go", "mod-g"))).toList();
    var bar = MenuBar.of("App", menus);
    assertThat(bar.stream().map(MenuBar.Submenu::title).toList())
        .isEqualTo(
            java.util.stream.Stream.concat(
                    java.util.stream.Stream.concat(
                        java.util.stream.Stream.of("App"), names.stream()),
                    java.util.stream.Stream.of("Window"))
                .toList());
  }
}
