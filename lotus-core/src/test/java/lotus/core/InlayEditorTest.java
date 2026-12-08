package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Inlay;
import lotus.api.Next;
import lotus.api.Paints;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;
import org.assertj.core.data.Offset;

/**
 * An editor with inlays and paints: the row shows the inlay's text in its look, a press on the
 * inlay puts the caret at its index, the caret steps over it, typing changes the text alone, and
 * paints lie over the highlighter's colours.
 */
class InlayEditorTest {

  private static final Ui<Object> UI = Ui.of();
  private static final Style HINT =
      Style.empty().color(Color.rgb(120, 120, 120)).background(Color.rgb(230, 230, 230));
  private static final Style NAME = Style.empty().color(Color.rgb(200, 0, 0));

  private static Headless<String, Object> editor(String text, List<Inlay> inlays, Paints paints) {
    Program<String, Object> program =
        Program.of(
            text,
            Cmd.none(),
            (t, ui) ->
                UI.column(
                        UI.editor(t, x -> x).autofocus(true).inlays(inlays).paints(paints).grow(1))
                    .grow(1),
            (t, msg) -> Next.of((String) msg));
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static Headless<String, Object> highlighted(
      String text, List<Inlay> inlays, Highlighter h) {
    Program<String, Object> program =
        Program.of(
            text,
            Cmd.none(),
            (t, ui) ->
                UI.column(UI.editor(t, x -> x).autofocus(true).inlays(inlays).highlight(h).grow(1))
                    .grow(1),
            (t, msg) -> Next.of((String) msg));
    return Headless.start(program, Size.of(400, 200), TextMeasurer.monospace(), Platform.MAC)
        .settle();
  }

  private static Interaction.EditorView view(Headless<?, ?> app) {
    return app.overlay().editors().values().iterator().next();
  }

  private static Interaction.Area area(Headless<?, ?> app) {
    return app.interaction().area().orElseThrow();
  }

  @Example
  void theRowShowsTheInlayInItsLookWithAPill() {
    var app = editor("call(true)", List.of(new Inlay(5, "on:", HINT, false, true)), Paints.NONE);
    var row = view(app).rows().getFirst();
    assertThat(row.text()).isEqualTo("call(on: true)");
    assertThat(row.runs()).anyMatch(t -> t.start() == 5 && t.end() == 9 && t.style().equals(HINT));
    assertThat(view(app).pills()).hasSize(1);
  }

  @Example
  void aPaintWithABackgroundHasAPillBehindItsTextAndOneWithoutHasNone() {
    var app =
        editor(
            "see @pom.xml now",
            List.of(),
            Paints.of(List.of(new Paints.Paint(4, 12, HINT), new Paints.Paint(13, 16, NAME))));
    var v = view(app);
    assertThat(v.rows().getFirst().text()).isEqualTo("see @pom.xml now");
    assertThat(v.pills()).hasSize(1);
    float cell =
        TextMeasurer.monospace().caretX("0000000000", v.spec(), 10) / 10; // monospace: one advance
    var pill = v.pills().getFirst().rect();
    assertThat(pill.width()).isCloseTo(8 * cell + 2 * Editors.PILL_PAD, Offset.offset(0.5f));
  }

  @Example
  void aPressOnTheInlayPutsTheCaretAtItsIndexAndTheCaretStepsOverIt() {
    var app = editor("call(true)", List.of(new Inlay(5, "on:", HINT, false, true)), Paints.NONE);
    var v = view(app);
    float cell =
        v.rows().getFirst().text().isEmpty()
            ? 0
            : TextMeasurer.monospace().caretX("0", v.spec(), 1);
    app.click(v.left() + cell * 6.5f, v.rows().getFirst().y() + v.lineHeight() / 2);
    assertThat(area(app).edit().caret()).isEqualTo(5);
    app.key("right");
    assertThat(area(app).edit().caret()).isEqualTo(6);
    app.key("left").key("left");
    assertThat(area(app).edit().caret()).isEqualTo(4);
    app.type("x").frame();
    assertThat(app.state()).isEqualTo("callx(true)");
  }

  @Example
  void theCaretAtTheIndexIsDrawnBeforeTheInlay() {
    var app = editor("call(true)", List.of(new Inlay(5, "on:", HINT, false, true)), Paints.NONE);
    var v = view(app);
    app.click(v.left() + 0.1f, v.rows().getFirst().y() + 1)
        .key("right")
        .key("right")
        .key("right")
        .key("right")
        .key("right")
        .frame();
    float cell = TextMeasurer.monospace().caretX("0", v.spec(), 1);
    assertThat(view(app).caret().orElseThrow().x())
        .isCloseTo(v.left() + 5 * cell, Offset.offset(0.5f));
  }

  @Example
  void paintsLieOverTheHighlightersColours() {
    var app = editor("int name = 1;", List.of(), Paints.of(List.of(new Paints.Paint(4, 8, NAME))));
    var runs = view(app).rows().getFirst().runs();
    assertThat(runs).anyMatch(t -> t.start() == 4 && t.end() == 8 && t.style().equals(NAME));
  }

  @Example
  void theHighlightersColoursStayOnTheirCharactersAfterAnInlay() {
    Highlighter keyword =
        (line, state) -> {
          int at = line.indexOf("new");
          return new Highlighter.Line(
              at < 0 ? List.of() : List.of(new Highlighter.Token(at, at + 3, NAME)), state);
        };
    var app =
        highlighted("var g = new G();", List.of(new Inlay(5, ": G", HINT, false, false)), keyword);
    var row = view(app).rows().getFirst();
    assertThat(row.text()).isEqualTo("var g: G = new G();");
    int k = row.text().indexOf("new");
    assertThat(row.runs())
        .anyMatch(t -> t.start() == k && t.end() == k + 3 && t.style().equals(NAME));
  }

  @Example
  void anInlayPastTheTextShowsNothing() {
    var app = editor("ab", List.of(Inlay.of(9, "x", HINT)), Paints.NONE);
    assertThat(view(app).rows().getFirst().text()).isEqualTo("ab");
    assertThat(view(app).pills()).isEmpty();
  }
}
