package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Align;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/**
 * Streaming commands deliver every message in order, then their end; stacked layers share one
 * rectangle.
 */
class StreamAndStackTest {

  private static final Ui<String> UI = Ui.of();

  @Property(tries = 200)
  void aStreamDeliversWhatItEmitsInOrderThenItsEnd(
      @ForAll @Size(max = 20) List<@StringLength(min = 1, max = 5) String> parts,
      @ForAll boolean fails) {
    var program =
        Program.<List<String>, String>of(
            List.of(),
            Cmd.<String>stream(
                emit -> {
                  for (var p : parts) {
                    emit.accept(p);
                  }
                  if (fails) {
                    throw new IllegalStateException("broke");
                  }
                },
                r -> r.fold(v -> "done", e -> "failed: " + e)),
            (s, ui) -> UI.column(),
            (s, m) -> {
              var next = new ArrayList<>(s);
              next.add(m);
              return Next.of(next);
            });
    try (var loop = Loop.inline(program, lotus.core.Size.of(100, 100), Trees.TEXT)) {
      while (loop.frame()) {
        // run until no message is left
      }
      var expected = new ArrayList<>(parts);
      expected.add(fails ? "failed: broke" : "done");
      assertThat(loop.state()).isEqualTo(expected);
    }
  }

  @Property(tries = 200)
  void stackedChildrenShareTheRectangleAndTheTopOneTakesThePress(
      @ForAll @IntRange(min = 50, max = 400) int w,
      @ForAll @IntRange(min = 50, max = 400) int h,
      @ForAll @IntRange(min = 10, max = 40) int side) {
    Node<String> base = UI.column(UI.row().grow(1).onPress("base")).grow(1);
    Node<String> dialog = UI.row().width(side).height(side).onPress("dialog");
    var m =
        Layout.measure(
            UI.stack(base, UI.stack(dialog).align(Align.CENTER)),
            lotus.core.Size.of(w, h),
            Trees.TEXT);
    var layers = m.root().children();
    assertThat(layers.get(0).bounds()).isEqualTo(m.root().bounds());
    var box = layers.get(1).children().getFirst().bounds();
    assertThat(box.width()).isEqualTo(side);
    assertThat(box.x() + side / 2f).isEqualTo(w / 2f);
    assertThat(box.y() + side / 2f).isEqualTo(h / 2f);
    assertThat(HitTest.pressAt(m, Point.of(w / 2f, h / 2f))).contains("dialog");
    // the full-size layer is on top everywhere: the page under it takes no press
    assertThat(HitTest.pressAt(m, Point.of(1, 1))).isEmpty();
  }

  @net.jqwik.api.Example
  void aLayerOverAFocusedFieldHidesItsRing() {
    Node<String> field = UI.input("", "", v -> v).width(200);
    var tab = new Interaction.KeyDown(lotus.api.Keystroke.parse("tab", lotus.api.Platform.MAC));
    var open = Layout.measure(UI.column(field), lotus.core.Size.of(300, 200), Trees.TEXT);
    var s =
        Interaction.step(
                Interaction.<String>initial(), tab, open, Trees.TEXT, lotus.api.Platform.MAC)
            .state();
    assertThat(Interaction.overlay(s, open, Trees.TEXT, lotus.api.Platform.MAC).ring()).isPresent();
    var covered =
        Layout.measure(
            UI.stack(UI.column(field), UI.row().onPress("close")),
            lotus.core.Size.of(300, 200),
            Trees.TEXT);
    var under =
        Interaction.step(
                Interaction.<String>initial(), tab, covered, Trees.TEXT, lotus.api.Platform.MAC)
            .state();
    assertThat(Interaction.overlay(under, covered, Trees.TEXT, lotus.api.Platform.MAC).ring())
        .isEmpty();
  }
}
