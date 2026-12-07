package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Color;
import lotus.api.Node;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * A scrolling box's thumb is drawn over the whole tree, so one under a layer drawn after it (a
 * dialog, a menu, a scrim) is left out; a layer with no background, or one elsewhere, leaves it.
 */
class ScrollbarCoverTest {

  private static final Ui<Object> UI = Ui.of();
  private static final Rect BAR = new Rect(590, 100, 6, 200);

  private static LayoutBox<Object> box(
      Node<Object> node, Rect at, List<LayoutBox<Object>> children) {
    return new LayoutBox<>(node, at, children);
  }

  /** The window: the page (a row holding the scrolling list) and then {@code over}, stacked. */
  private static List<LayoutBox<Object>> path(LayoutBox<Object> over) {
    var list = box(UI.column(), new Rect(300, 0, 300, 600), List.of());
    var page =
        box(
            UI.row(),
            new Rect(0, 0, 600, 600),
            List.of(box(UI.column(), new Rect(0, 0, 300, 600), List.of()), list));
    var root = box(UI.stack(), new Rect(0, 0, 600, 600), List.of(page, over));
    return List.of(root, page, list);
  }

  @Example
  void aDialogOverTheThumbHidesIt() {
    var panel =
        box(UI.column().background(Color.rgb(32, 32, 32)), new Rect(100, 50, 520, 500), List.of());
    var layer =
        box(
            UI.column(),
            new Rect(0, 0, 600, 600),
            List.of(panel)); // the layer itself paints nothing
    assertThat(Interaction.covered(path(layer), BAR)).isTrue();
  }

  @Example
  void aScrimOverTheThumbHidesIt() {
    var scrim =
        box(
            UI.column().background(Color.rgb(0, 0, 0).withAlpha(0.4)),
            new Rect(0, 0, 600, 600),
            List.of());
    assertThat(Interaction.covered(path(scrim), BAR)).isTrue();
  }

  @Example
  void aLayerElsewhereOrWithoutBackgroundLeavesIt() {
    var toast =
        box(UI.column().background(Color.rgb(32, 32, 32)), new Rect(10, 500, 200, 60), List.of());
    assertThat(Interaction.covered(path(toast), BAR)).isFalse();
    var clear =
        box(UI.column(), new Rect(0, 0, 600, 600), List.of()); // a menu's catcher of presses
    assertThat(Interaction.covered(path(clear), BAR)).isFalse();
  }

  @Example
  void whatComesBeforeTheListNeverCoversIt() {
    var list = box(UI.column(), new Rect(300, 0, 300, 600), List.of());
    var under =
        box(UI.column().background(Color.rgb(32, 32, 32)), new Rect(0, 0, 600, 600), List.of());
    var root = box(UI.stack(), new Rect(0, 0, 600, 600), List.of(under, list));
    assertThat(Interaction.covered(List.of(root, list), BAR)).isFalse();
  }
}
