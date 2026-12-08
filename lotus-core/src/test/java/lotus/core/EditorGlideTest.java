package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * A mouse wheel's notches glide an editor to where they take it; a trackpad's exact amounts move it
 * at once. Laws: a glide ends where the same wheel moved at once would have put the editor; a notch
 * does not move the editor before time passes; any other move of the editor ends the glide.
 */
class EditorGlideTest {

  private static Headless<String, String> editor() {
    var text = new StringBuilder();
    for (int i = 0; i < 400; i++) {
      text.append("line ").append(i).append('\n');
    }
    Program<String, String> program =
        Program.of(
            text.toString(),
            Cmd.none(),
            (s, ui) ->
                Ui.<String>of()
                    .column(Ui.<String>of().editor(s, t -> t).autofocus(true).grow(1))
                    .grow(1),
            (s, m) -> Next.of(m));
    return Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
  }

  private static float top(Headless<String, String> app) {
    return app.interaction().areas().values().iterator().next().scrollY();
  }

  @Example
  void aNotchGlidesWhereTheSameExactWheelJumps() {
    var exact = editor().scroll(300, 150, 120);
    var glided = editor().notch(300, 150, 120);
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
    var app = editor().notch(300, 150, 400);
    app.advance(Duration.ofMillis(30));
    float midway = top(app);
    app.scroll(300, 150, 10);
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
    var exact = editor();
    var glided = editor();
    for (int dy : notches) {
      exact.scroll(300, 150, dy);
      glided.notch(300, 150, dy).advance(Duration.ofMillis(gapMillis));
    }
    glided.idle();
    assertThat(top(glided)).isEqualTo(top(exact));
  }
}
