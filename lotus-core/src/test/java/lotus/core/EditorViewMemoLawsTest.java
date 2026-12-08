package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import lotus.api.EditorOptions;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The editor's view is kept on what it is drawn from ({@link Editors#view}): it equals the view
 * worked out afresh after any run of input, and a frame that changes none of its inputs gives back
 * the same instance.
 */
class EditorViewMemoLawsTest {

  /** One thing the user does to the editor. */
  sealed interface Act {}

  record Type(String text) implements Act {}

  record Key(String keystroke) implements Act {}

  record Wheel(float dy) implements Act {}

  record Hover(float x, float y) implements Act {}

  record Wait(int millis) implements Act {}

  @Provide
  Arbitrary<List<Act>> acts() {
    Arbitrary<Act> type =
        Arbitraries.strings().withChars("ab \n").ofMinLength(1).ofMaxLength(3).map(Type::new);
    Arbitrary<Act> key =
        Arbitraries.of("left", "right", "shift-right", "down", "up", "backspace").map(Key::new);
    Arbitrary<Act> wheel = Arbitraries.of(-40f, 40f, 120f).map(Wheel::new);
    Arbitrary<Act> hover =
        Arbitraries.integers()
            .between(0, 390)
            .flatMap(x -> Arbitraries.integers().between(0, 190).map(y -> (Act) new Hover(x, y)));
    Arbitrary<Act> wait = Arbitraries.of(100, 300, 600).map(Wait::new);
    return Arbitraries.oneOf(type, key, wheel, hover, wait).list().ofMaxSize(25);
  }

  @Property(tries = 200)
  void theKeptViewIsTheViewWorkedOutAfresh(@ForAll("acts") List<Act> acts) {
    var app = EditorOptionsTest.editor(EditorOptionsTest.CODE, EditorOptions.DEFAULT);
    for (var act : acts) {
      switch (act) {
        case Type(var text) -> app.type(text);
        case Key(var keystroke) -> app.key(keystroke);
        case Wheel(var dy) -> app.scroll(200, 100, dy);
        case Hover(var x, var y) -> app.hover(x, y);
        case Wait(var millis) -> app.advance(Duration.ofMillis(millis));
      }
      app.frame();
      var kept = EditorOptionsTest.view(app);
      Editors.forget();
      assertThat(EditorOptionsTest.view(app)).isEqualTo(kept);
    }
  }

  @Example
  void anUnchangedEditorIsTheSameView() {
    var app = EditorOptionsTest.editor(EditorOptionsTest.CODE, EditorOptions.DEFAULT);
    var first = EditorOptionsTest.view(app);
    assertThat(EditorOptionsTest.view(app)).isSameAs(first);
    app.type("x").frame();
    assertThat(EditorOptionsTest.view(app)).isNotSameAs(first);
  }
}
