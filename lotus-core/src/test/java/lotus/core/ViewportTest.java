package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.TextRange;
import lotus.api.Viewport;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * An editor tells the program where it is scrolled and what is folded, and takes the same back as a
 * request: a file opens again as it was left.
 */
class ViewportTest {

  static final String CODE = lines(200);

  static String lines(int n) {
    var out = new StringBuilder();
    for (int i = 0; i < n; i++) {
      out.append(i % 10 == 0 ? "block " + i + " {\n" : "    line " + i + "\n");
    }
    return out.toString();
  }

  record Model(
      String text,
      List<Viewport> told,
      Viewport ask,
      int selectFrom,
      int selectTo,
      boolean backwards) {}

  sealed interface Msg permits Edit, Seen, Ask {}

  record Edit(String text) implements Msg {}

  record Seen(Viewport view) implements Msg {}

  record Ask(Viewport view, int from, int to, boolean backwards) implements Msg {}

  static Next<Model, Msg> update(Model m, Msg msg) {
    return switch (msg) {
      case Edit(var t) ->
          Next.of(new Model(t, m.told(), m.ask(), m.selectFrom(), m.selectTo(), m.backwards()));
      case Seen(var v) -> {
        var told = new ArrayList<>(m.told());
        told.add(v);
        yield Next.of(
            new Model(m.text(), told, m.ask(), m.selectFrom(), m.selectTo(), m.backwards()));
      }
      case Ask(var v, var a, var b, var back) ->
          Next.of(new Model(m.text(), m.told(), v, a, b, back));
    };
  }

  static Headless<Model, Msg> start(Viewport ask, int from, int to, boolean backwards) {
    Program<Model, Msg> p =
        Program.of(
            new Model(CODE, List.of(), ask, from, to, backwards),
            (m, ui) -> {
              var editor =
                  ui.editor(m.text(), Edit::new)
                      .autofocus(true)
                      .grow(1)
                      .lineNumbers(true)
                      .minimap(false)
                      .folding(true)
                      .onView(Seen::new);
              if (m.ask() != null) {
                editor =
                    editor.restore(
                        new TextRange(m.selectFrom(), m.selectTo()),
                        m.backwards(),
                        m.ask(),
                        "restore");
              }
              return ui.column(editor);
            },
            ViewportTest::update);
    return Headless.start(p, Size.of(400, 300), TextMeasurer.monospace(), Platform.MAC).settle();
  }

  @Example
  void anEditorSaysNothingOfItsFirstView() {
    var app = start(null, 0, 0, false);
    assertThat(app.state().told()).isEmpty();
  }

  @Example
  void scrollingTellsTheLineAtTheTop() {
    var app = start(null, 0, 0, false);
    app.scroll(100, 100, 17.5f * 40).settle();
    assertThat(app.state().told()).isNotEmpty();
    assertThat(app.state().told().getLast().top()).isEqualTo(40);
    assertThat(app.state().told().getLast().folds()).isEmpty();
  }

  @Example
  void foldingTellsTheClosedHeaders() {
    var app = start(null, 0, 0, false);
    app.key("mod-alt-bracketleft").settle();
    assertThat(app.state().told()).isNotEmpty();
    assertThat(app.state().told().getLast().folds()).containsExactly(0);
  }

  @Example
  void aRestoreScrollsToTheLineAndFoldsTheHeaders() {
    var app = start(new Viewport(50, List.of(0, 10, 20)), 5, 9, false);
    var area = app.interaction().area().orElseThrow();
    assertThat(area.folds()).extracting(f -> f.header()).containsExactly(0, 10, 20);
    assertThat(area.scrollY()).isEqualTo((50 - 9 - 9 - 9) * 17.5f);
    assertThat(app.state().told()).as("what the program asked for is not told back").isEmpty();
  }

  @Example
  void aRestoreWithoutFoldsPutsTheLineAtTheTop() {
    var app = start(new Viewport(50, List.of()), 0, 0, false);
    assertThat(app.interaction().area().orElseThrow().scrollY()).isEqualTo(50 * 17.5f);
    assertThat(app.overlay().editors().values().iterator().next().rows().getFirst().number())
        .isEqualTo(51);
  }

  @Example
  void aSelectionMadeBackwardsComesBackBackwards() {
    var app = start(new Viewport(0, List.of()), 8, 20, true);
    var edit = app.interaction().area().orElseThrow().edit();
    assertThat(edit.caret()).isEqualTo(8);
    assertThat(edit.anchor()).isEqualTo(20);
  }

  @Example
  void aFoldThatHeadsNothingNowIsLeftOpen() {
    var app = start(new Viewport(0, List.of(1, 500)), 0, 0, false);
    assertThat(app.interaction().area().orElseThrow().folds()).isEmpty(); // line 1 is a plain line
  }

  @Example
  void aCaretInsideARestoredFoldOpensIt() {
    var app = start(new Viewport(0, List.of(0)), 30, 30, false);
    assertThat(app.interaction().area().orElseThrow().folds())
        .isEmpty(); // the caret is inside block 0
  }

  @Property(tries = 40)
  void whatAnEditorTellsIsWhatARestoreTakesBack(@ForAll @IntRange(min = 0, max = 150) int top) {
    var app = start(null, 0, 0, false);
    app.scroll(100, 100, 17.5f * top).settle();
    var told = app.state().told();
    var seen = told.isEmpty() ? Viewport.START : told.getLast();
    var again = start(seen, 0, 0, false);
    assertThat(again.interaction().area().orElseThrow().scrollY())
        .isEqualTo(app.interaction().area().orElseThrow().scrollY());
  }
}
