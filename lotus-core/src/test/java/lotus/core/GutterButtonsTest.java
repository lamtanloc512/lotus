package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Cursor;
import lotus.api.GutterButton;
import lotus.api.Icon;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/**
 * Buttons in an editor's gutter ({@link GutterButton}): where they stand, what a press sends, and
 * that text stays.
 */
class GutterButtonsTest {

  private static final Ui<Object> UI = Ui.of();
  private static final Icon PLAY = Icon.lucide("play", "M6 3l14 9-14 9z");

  private static String lines(int n) {
    var text = new StringBuilder();
    for (int i = 0; i < n; i++) {
      text.append("line ").append(i).append('\n');
    }
    return text.toString();
  }

  private static Headless<List<Object>, Object> editor(
      List<GutterButton<Object>> buttons, boolean numbers) {
    Program<List<Object>, Object> program =
        Program.of(
            List.of(),
            Cmd.none(),
            (log, ui) ->
                UI.column(
                        UI.editor(lines(40), t -> t)
                            .lineNumbers(numbers)
                            .onCaret(p -> "caret " + p.index())
                            .gutterButtons(buttons)
                            .folding(true)
                            .grow(1))
                    .grow(1),
            (log, msg) -> {
              var next = new ArrayList<>(log);
              next.add(msg);
              return Next.of(next);
            });
    return Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
  }

  private static GutterButton<Object> run(int line) {
    return new GutterButton<>(line, PLAY, Optional.empty(), "run " + line);
  }

  private static Interaction.EditorView view(Headless<List<Object>, Object> app) {
    return app.overlay().editors().values().iterator().next();
  }

  @Example
  void aButtonStandsOnItsLinesNumberAndAPressSendsItsMessage() {
    var app = editor(List.of(run(2)), true);
    var v = view(app);
    var buttons = v.gutterView().buttons();
    assertThat(buttons).hasSize(1);
    var cell = buttons.getFirst().cell();
    assertThat(cell.y()).isEqualTo(v.rows().get(2).y());
    assertThat(cell.x() + cell.width()).isEqualTo(v.gutterView().numbersRight());
    app.click(cell.x() + cell.width() / 2, cell.y() + cell.height() / 2).settle();
    assertThat(app.state()).contains("run 2");
    assertThat(app.state()).as("the caret does not go to the line").doesNotContain("caret 14");
  }

  @Example
  void thePointerOverAButtonIsTheHandAndLightsIt() {
    var app = editor(List.of(run(1)), true);
    var cell = view(app).gutterView().buttons().getFirst().cell();
    app.hover(cell.x() + 2, cell.y() + 2).settle();
    assertThat(app.cursor()).isEqualTo(Cursor.HAND);
    assertThat(view(app).gutterView().buttons().getFirst().hot()).isTrue();
  }

  @Property(tries = 30)
  void buttonsNeverMoveTheText(@ForAll @IntRange(max = 60) int line) {
    var without = view(editor(List.of(), true));
    var with = view(editor(List.of(run(line)), true));
    assertThat(with.left()).isEqualTo(without.left());
    assertThat(with.gutter()).isEqualTo(without.gutter());
    assertThat(with.gutterView().buttons())
        .hasSize(line < 41 && with.rows().stream().anyMatch(r -> r.number() == line + 1) ? 1 : 0);
  }

  @Example
  void anEditorWithoutLineNumbersDrawsNone() {
    assertThat(view(editor(List.of(run(0)), false)).gutterView().buttons()).isEmpty();
  }

  @Example
  void aPressBesideAButtonIsAPressOnTheGutterAsBefore() {
    var app = editor(List.of(run(2)), true);
    var v = view(app);
    float y = v.rows().get(5).y() + 2;
    app.click(v.gutterView().numbersRight() - 4, y).settle();
    assertThat(app.state()).noneMatch(m -> m.toString().startsWith("run"));
  }
}
