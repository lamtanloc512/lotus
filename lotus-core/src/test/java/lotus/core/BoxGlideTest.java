package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Update;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * A mouse wheel's notches glide a scrolling box (a panel, a list) to where they take it, as they
 * glide an editor; a trackpad's exact amounts move it at once. Laws: a glide ends where the same
 * wheel moved at once would have put the box; a notch does not move the box before time passes; a
 * trackpad move ends the glide where it stands.
 */
class BoxGlideTest {

  private static Headless<Integer, Update<Integer>> panel() {
    var program =
        Program.<Integer>simple(
            0,
            (count, ui) -> {
              var rows = new ArrayList<Node.Keyed<Update<Integer>>>();
              for (int i = 0; i < 200; i++) {
                rows.add(ui.row().style(Style.empty().height(30)).key("row-" + i));
              }
              return ui.column(ui.column(rows).scrollY().grow(1));
            });
    return Headless.start(program, Size.of(300, 300), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static float top(Headless<Integer, Update<Integer>> app) {
    var box = Scrolling.boxes(app.laidOut()).entrySet().iterator().next();
    return Interaction.offset(app.interaction(), box.getKey(), box.getValue());
  }

  @Example
  void aNotchGlidesWhereTheSameExactWheelJumps() {
    var exact = panel().scroll(150, 150, 120);
    var glided = panel().notch(150, 150, 120);
    assertThat(top(glided)).as("not moved before time passes").isZero();
    glided.advance(Duration.ofMillis(40));
    assertThat(top(glided)).isStrictlyBetween(0f, top(exact));
    assertThat(glided.moving()).isTrue();
    glided.idle();
    assertThat(top(glided)).isEqualTo(top(exact));
    assertThat(glided.moving()).isFalse();
  }

  @Example
  void aTrackpadMoveEndsTheGlide() {
    var app = panel().notch(150, 150, 400);
    app.advance(Duration.ofMillis(30));
    float midway = top(app);
    app.scroll(150, 150, 10);
    assertThat(top(app)).isEqualTo(midway + 10);
    app.idle();
    assertThat(top(app)).as("the glide did not pull it on").isEqualTo(midway + 10);
  }

  @Provide
  Arbitrary<List<Integer>> notches() {
    return Arbitraries.integers().between(-400, 400).list().ofMinSize(1).ofMaxSize(6);
  }

  @Property(tries = 50)
  void notchesEndWhereTheSameWheelsMovedAtOnceEnd(
      @ForAll("notches") List<Integer> notches,
      @ForAll @IntRange(min = 0, max = 60) int gapMillis) {
    var exact = panel();
    var glided = panel();
    for (int dy : notches) {
      exact.scroll(150, 150, dy);
      glided.notch(150, 150, dy).advance(Duration.ofMillis(gapMillis));
    }
    glided.idle();
    assertThat(top(glided)).isEqualTo(top(exact));
  }
}
