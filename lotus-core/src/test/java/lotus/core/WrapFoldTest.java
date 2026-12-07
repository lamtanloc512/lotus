package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Platform;
import lotus.api.Program;
import net.jqwik.api.Example;

/**
 * Soft wrap (task 1.8) and folding (task 1.9) in the editor runtime, through the display map (task
 * 1.7).
 */
class WrapFoldTest {

  static Headless<Notes.Model, Notes.Msg> editor(String text, boolean wrap, boolean folding) {
    Program<Notes.Model, Notes.Msg> p =
        Program.of(
            new Notes.Model(text, null, null, 0),
            (m, ui) ->
                ui.column(
                    ui.editor(m.text(), Notes.Edit::new)
                        .onCaret(Notes.Caret::new)
                        .autofocus(true)
                        .grow(1)
                        .lineNumbers(true)
                        .minimap(false)
                        .wrap(wrap)
                        .folding(folding)),
            Notes::update);
    return Headless.start(p, Size.of(200, 200), TextMeasurer.monospace(), Platform.MAC);
  }

  static Interaction.EditorView view(Headless<Notes.Model, Notes.Msg> app) {
    return app.overlay().editors().values().iterator().next();
  }

  static Interaction.Area area(Headless<Notes.Model, Notes.Msg> app) {
    return app.interaction().area().orElseThrow();
  }

  static final String LONG = "alpha beta gamma delta epsilon zeta eta theta iota kappa\nend";

  @Example
  void aLongLineWrapsIntoRowsAndOnlyItsFirstRowIsNumbered() {
    var app = editor(LONG, true, false).frame();
    var rows = view(app).rows();
    assertThat(rows.size()).isGreaterThan(2);
    assertThat(rows.get(0).continued()).isFalse();
    assertThat(rows.get(1).continued()).isTrue();
    assertThat(rows.getLast().text()).isEqualTo("end");
    assertThat(rows.getLast().continued()).isFalse();
    // nothing is wider than the editor: no sideways scroll
    float right = view(app).box().bounds().x() + view(app).box().bounds().width();
    assertThat(view(app).caret().orElseThrow().x()).isLessThan(right);
  }

  @Example
  void downMovesARowAtATimeOnAWrappedLine() {
    var app = editor(LONG, true, false).frame();
    app.key("down").frame();
    int caret = area(app).edit().caret();
    assertThat(caret)
        .isGreaterThan(0)
        .isLessThan(LONG.indexOf('\n')); // still on line 1, its second row
    app.key("up").frame();
    assertThat(area(app).edit().caret()).isZero();
    app.key("mod-down").frame();
    assertThat(area(app).edit().caret()).isEqualTo(LONG.length());
  }

  @Example
  void endOfARowIsNotTheEndOfItsLineWithoutWrap() {
    var plain = editor(LONG, false, false).frame();
    assertThat(view(plain).rows()).hasSize(2);
    assertThat(view(plain).rows().get(0).continued()).isFalse();
  }

  static final String CODE = "def f():\n    a = 1\n    b = 2\n\ndef g():\n    pass\n";

  @Example
  void foldingKeysCloseAndOpenTheBlockAtTheCaret() {
    var app = editor(CODE, false, true).frame();
    assertThat(view(app).rows().get(0).fold()).isEqualTo(Interaction.FoldMark.OPEN);
    app.key("down").key("mod-alt-bracketleft").frame();
    assertThat(area(app).folds()).containsExactly(new DisplayMap.Fold(0, 2));
    assertThat(view(app).rows().get(0).fold()).isEqualTo(Interaction.FoldMark.FOLDED);
    assertThat(view(app).rows()).extracting(Interaction.Row::number).startsWith(1, 4, 5);
    assertThat(view(app).ellipses()).hasSize(1);
    assertThat(area(app).edit().caret()).as("the caret leaves the hidden lines").isEqualTo(8);
    app.key("mod-alt-bracketright").frame();
    assertThat(area(app).folds()).isEmpty();
    app.key("mod-alt-shift-bracketleft").frame();
    assertThat(area(app).folds())
        .containsExactly(new DisplayMap.Fold(0, 2), new DisplayMap.Fold(4, 5));
    app.key("mod-alt-shift-bracketright").frame();
    assertThat(area(app).folds()).isEmpty();
  }

  @Example
  void downStepsOverAClosedFoldAndTypingInsideOpensIt() {
    var app = editor(CODE, false, true).frame();
    app.key("mod-alt-bracketleft").frame();
    app.key("down").frame();
    assertThat(app.state().caret().line()).as("past the fold").isEqualTo(4);
    app.key("up").key("end").frame();
    assertThat(area(app).folds()).hasSize(1);
    app.key("enter").type("    c = 3").frame(); // a new line inside the fold's block opens it
    assertThat(app.state().text()).startsWith("def f():\n    c = 3\n");
    assertThat(area(app).folds()).isEmpty();
    app.key("mod-z").key("mod-z").frame(); // the typing, then the new line
    assertThat(app.state().text()).isEqualTo(CODE);
  }

  @Example
  void anEditAboveAFoldMovesItAndAClickOnTheMarkerOpensIt() {
    var app = editor(CODE, false, true).frame();
    app.key("down").key("down").key("down").key("down").key("mod-alt-bracketleft").frame();
    assertThat(area(app).folds()).containsExactly(new DisplayMap.Fold(4, 5));
    app.key("mod-up").key("enter").frame();
    assertThat(area(app).folds()).containsExactly(new DisplayMap.Fold(5, 6));
    var v = view(app);
    var row =
        v.rows().stream()
            .filter(r -> r.fold() == Interaction.FoldMark.FOLDED)
            .findFirst()
            .orElseThrow();
    float x =
        v.gutterView().folds().x()
            + v.gutterView().folds().width() / 2; // the marker's place, in the fold column
    app.click(x, row.y() + v.lineHeight() / 2).frame();
    assertThat(area(app).folds()).isEmpty();
    app.click(x, row.y() + v.lineHeight() / 2).frame();
    assertThat(area(app).folds()).containsExactly(new DisplayMap.Fold(5, 6));
  }
}
