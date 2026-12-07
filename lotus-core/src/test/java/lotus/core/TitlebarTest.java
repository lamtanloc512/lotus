package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * A drawn title bar: its empty parts move the window, what is pressable inside it keeps its clicks.
 */
class TitlebarTest {

  private static final Ui<String> UI = Ui.of();

  /** A 40-pixel bar holding a 30-pixel button at x 100, over a body with a text field. */
  private static Measured<String> frame() {
    Node<String> bar =
        UI.row(UI.row().width(100), UI.row().width(30).height(30).onPress("tab"))
            .height(40)
            .dragWindow();
    Node<String> tree = UI.column(bar, UI.input("", "", v -> v).grow(1));
    return Layout.measure(tree, Size.of(400, 300), Trees.TEXT);
  }

  private static Interaction.Step<String> press(
      Interaction.State<String> s, Point at, Measured<String> m) {
    var down =
        Interaction.step(
            s, new Interaction.PointerInput(new Pointer.Down(at)), m, Trees.TEXT, Platform.MAC);
    return down;
  }

  @Property(tries = 200)
  void theEmptyBarMovesTheWindowAndKeepsFocus(
      @ForAll @IntRange(min = 140, max = 399) int x, @ForAll @IntRange(min = 0, max = 39) int y) {
    var m = frame();
    var focused = press(Interaction.initial(), Point.of(200, 200), m).state(); // into the field
    focused =
        Interaction.step(
                focused,
                new Interaction.PointerInput(new Pointer.Up(Point.of(200, 200))),
                m,
                Trees.TEXT,
                Platform.MAC)
            .state();
    assertThat(focused.focus()).isPresent();
    var step = press(focused, Point.of(x, y), m);
    assertThat(step.effects())
        .filteredOn(e -> !(e instanceof Interaction.SetCursor<String>))
        .containsExactly(new Interaction.MoveWindow<>(1));
    assertThat(step.state().focus()).isEqualTo(focused.focus());
  }

  @Property(tries = 100)
  void aButtonInTheBarIsPressedNotDragged(
      @ForAll @IntRange(min = 100, max = 129) int x, @ForAll @IntRange(min = 5, max = 29) int y) {
    var m = frame();
    var down = press(Interaction.initial(), Point.of(x, y), m);
    assertThat(down.effects()).noneMatch(e -> e instanceof Interaction.MoveWindow<String>);
    var up =
        Interaction.step(
            down.state(),
            new Interaction.PointerInput(new Pointer.Up(Point.of(x, y))),
            m,
            Trees.TEXT,
            Platform.MAC);
    assertThat(up.effects()).contains(new Interaction.Send<>("tab"));
  }

  @Property(tries = 50)
  void aDoubleClickOnTheBarAsksToZoom(@ForAll @IntRange(min = 140, max = 399) int x) {
    var m = frame();
    var s = Interaction.<String>initial();
    var first = press(s, Point.of(x, 20), m).state();
    first =
        Interaction.step(
                first,
                new Interaction.PointerInput(new Pointer.Up(Point.of(x, 20))),
                m,
                Trees.TEXT,
                Platform.MAC)
            .state();
    var second = press(first, Point.of(x, 20), m);
    assertThat(second.effects()).containsExactly(new Interaction.MoveWindow<>(2));
  }
}
