package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Anchor;
import lotus.api.Color;
import lotus.api.Modifier;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.FloatRange;
import net.jqwik.api.constraints.IntRange;

/**
 * Double clicks, menus on a secondary click, the middle button, menu items that press keys, and
 * where a menu opens.
 */
class MenuHandlersTest {

  private static final Ui<Object> UI = Ui.of();

  private static Interaction.Step<Object> feed(
      Interaction.State<Object> s, Pointer.Event e, Measured<Object> m) {
    return Interaction.step(s, new Interaction.PointerInput(e), m, Trees.TEXT, Platform.MAC);
  }

  private static List<Object> sent(Interaction.Step<Object> step) {
    var out = new ArrayList<Object>();
    for (var e : step.effects()) {
      if (e instanceof Interaction.Send<Object>(var message)) {
        out.add(message);
      }
    }
    return out;
  }

  /**
   * A click, then a double click: every click presses; the second of a pair also double-presses.
   */
  @Example
  void theSecondClickOfAPairDoublePresses() {
    Node<Object> tree = UI.column(UI.row().height(30).onPress("press").onDoublePress("double"));
    var m = Layout.measure(tree, Size.of(200, 100), Trees.TEXT);
    var at = Point.of(50, 15);
    var s = Interaction.initial();
    var sent = new ArrayList<Object>();
    for (int i = 0; i < 2; i++) {
      var down = feed(s, new Pointer.Down(at), m);
      sent.addAll(sent(down));
      var up = feed(down.state(), new Pointer.Up(at), m);
      sent.addAll(sent(up));
      s = up.state();
    }
    assertThat(sent).containsExactly("press", "double", "press");
  }

  /**
   * A node that asks for its place gets it wherever in it the secondary click lands: its corner and
   * its size, as a press would give it.
   */
  @Property(tries = 100)
  void aMenuAtTheNodeGetsTheNodesPlace(
      @ForAll @IntRange(min = 41, max = 119) int x, @ForAll @IntRange(min = 21, max = 49) int y) {
    Node<Object> chip = UI.row().width(80).height(30).onContextMenuAt(a -> a);
    var tree = UI.column(UI.row().height(20), UI.row(UI.row().width(40), chip)).grow(1);
    var m = Layout.measure(tree, Size.of(200, 100), Trees.TEXT);
    var step = feed(Interaction.initial(), new Pointer.SecondaryDown(Point.of(x, y)), m);
    assertThat(sent(step)).containsExactly(new Anchor(40, 20, 200, 100, 80, 30));
  }

  /**
   * The deepest node with a menu gets the secondary click, with the point and the window's size.
   */
  @Property(tries = 100)
  void aSecondaryClickOpensTheDeepestMenu(
      @ForAll @IntRange(min = 1, max = 199) int x, @ForAll @IntRange(min = 31, max = 99) int y) {
    Node<Object> tree =
        UI.column(UI.row().height(30).onContextMenu(a -> "inner"), UI.row().grow(1))
            .grow(1)
            .onContextMenu(a -> a);
    var m = Layout.measure(UI.column(tree).grow(1), Size.of(200, 100), Trees.TEXT);
    var inner = feed(Interaction.initial(), new Pointer.SecondaryDown(Point.of(x, 10)), m);
    assertThat(sent(inner)).containsExactly("inner");
    var outer = feed(Interaction.initial(), new Pointer.SecondaryDown(Point.of(x, y)), m);
    assertThat(sent(outer)).containsExactly(new Anchor(x, y, 200, 100));
  }

  /**
   * The middle button sends the message of the deepest node that takes it, and nothing else: no
   * press, no menu, no focus; over a node that takes none, nothing.
   */
  @Property(tries = 100)
  void theMiddleButtonSendsOnlyTheDeepestMiddlePress(
      @ForAll @IntRange(min = 1, max = 199) int x, @ForAll @IntRange(min = 31, max = 99) int y) {
    Node<Object> tab =
        UI.row(UI.input("hello", "", v -> "edit:" + v).width(60))
            .height(30)
            .onPress("press")
            .onContextMenu(a -> "menu")
            .onMiddlePress("close");
    Node<Object> tree = UI.column(tab, UI.row().grow(1).onPress("rest")).grow(1);
    var m = Layout.measure(UI.column(tree).grow(1), Size.of(200, 100), Trees.TEXT);
    var on = feed(Interaction.initial(), new Pointer.MiddleDown(Point.of(x, 10)), m);
    assertThat(sent(on)).containsExactly("close");
    assertThat(on.state().focus()).isEmpty();
    var off = feed(Interaction.initial(), new Pointer.MiddleDown(Point.of(x, y)), m);
    assertThat(sent(off)).isEmpty();
  }

  /**
   * A press sends the {@code onPressHeld} message for exactly the modifiers held, {@code mod} being
   * the platform's command key; with none held, or others, it sends its plain press.
   */
  @Property(tries = 200)
  void aPressWithModifiersHeldSendsTheirMessage(@ForAll Set<Modifier> held, @ForAll boolean mac) {
    var platform = mac ? Platform.MAC : Platform.LINUX;
    Node<Object> row =
        UI.row()
            .height(30)
            .onPress("press")
            .onPressHeld("mod", "toggle")
            .onPressHeld("shift", "range");
    var m = Layout.measure(UI.column(row).grow(1), Size.of(200, 100), Trees.TEXT);
    var at = Point.of(50, 15);
    var s =
        Interaction.step(
                Interaction.<Object>initial(), new Interaction.Held(held), m, Trees.TEXT, platform)
            .state();
    var down =
        Interaction.step(
            s, new Interaction.PointerInput(new Pointer.Down(at)), m, Trees.TEXT, platform);
    var up =
        Interaction.step(
            down.state(),
            new Interaction.PointerInput(new Pointer.Up(at)),
            m,
            Trees.TEXT,
            platform);
    var expected =
        held.equals(Set.of(platform.command()))
            ? "toggle"
            : held.equals(Set.of(Modifier.SHIFT)) ? "range" : "press";
    assertThat(sent(up)).containsExactly(expected);
  }

  /**
   * A menu item that presses mod-a for the field that has focus selects its text, and the menu
   * closes.
   */
  @Example
  void aMenuItemPressesKeysForTheFocusedField() {
    Node<Object> tree =
        UI.row(
            UI.input("hello", "", v -> "edit:" + v).width(150),
            UI.row().width(40).height(20).onPress("close").pressKeys("mod-a"));
    var m = Layout.measure(UI.column(tree).grow(1), Size.of(200, 100), Trees.TEXT);
    var s = Interaction.initial();
    var menu = feed(s, new Pointer.SecondaryDown(Point.of(10, 5)), m); // the field takes focus
    assertThat(menu.state().focus()).isPresent();
    var item = Point.of(170, 10);
    var down = feed(menu.state(), new Pointer.Down(item), m);
    var up = feed(down.state(), new Pointer.Up(item), m);
    assertThat(sent(up)).containsExactly("close");
    var edit = up.state().focus().flatMap(Interaction.Focus::edit).orElseThrow();
    assertThat(edit.selectionStart()).isZero();
    assertThat(edit.selectionEnd()).isEqualTo(5);
  }

  /**
   * A menu always lies inside the window, when the window can hold it, and at the point when it
   * fits.
   */
  @Property(tries = 300)
  void aMenuOpensInsideTheWindow(
      @ForAll @FloatRange(min = 0, max = 800) float x,
      @ForAll @FloatRange(min = 0, max = 600) float y,
      @ForAll @FloatRange(min = 20, max = 300) float w,
      @ForAll @FloatRange(min = 20, max = 300) float h) {
    var at = new Anchor(x, y, 800, 600).placement(w, h, 8);
    var place = new float[] {at.left(), at.top()};
    assertThat(place[0]).isBetween(8f, 800 - w - 8 + 0.001f);
    assertThat(place[1]).isGreaterThanOrEqualTo(8f);
    assertThat(place[1] + at.height()).isLessThanOrEqualTo(600 - 8 + 0.001f);
    if (x + Anchor.POINTER_GAP + w + 8 <= 800 && x + Anchor.POINTER_GAP >= 8) {
      assertThat(place[0]).isEqualTo(x + Anchor.POINTER_GAP);
    }
  }

  /**
   * A pressed box takes its active style until the button comes up; hovering alone takes the hover
   * style.
   */
  @Example
  void aPressedBoxShowsItsActiveStyle() {
    var hover = Color.rgb(1, 2, 3);
    var down = Color.rgb(9, 9, 9);
    Node<Object> tree =
        UI.column(
            UI.row()
                .width(100)
                .height(30)
                .onPress("go")
                .hover(Style.empty().background(hover))
                .active(Style.empty().background(down)));
    var m = Layout.measure(tree, Size.of(200, 100), Trees.TEXT);
    var at = Point.of(50, 15);
    var moved = feed(Interaction.initial(), new Pointer.Move(at), m);
    assertThat(background(moved.state(), m)).contains(hover);
    var pressed = feed(moved.state(), new Pointer.Down(at), m);
    assertThat(background(pressed.state(), m)).contains(down);
    var up = feed(pressed.state(), new Pointer.Up(at), m);
    assertThat(background(up.state(), m)).contains(hover);
  }

  private static Optional<Color> background(Interaction.State<Object> s, Measured<Object> m) {
    var styles = Interaction.overlay(s, m, Trees.TEXT, Platform.MAC).styles();
    return styles.values().stream().flatMap(st -> st.background().stream()).findFirst();
  }
}
