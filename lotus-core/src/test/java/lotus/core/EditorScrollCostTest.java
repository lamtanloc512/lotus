package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Rope;
import lotus.api.Ui;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.CharRange;

/**
 * An editor scrolled sideways reads its text's lines for the longest one once per text, not once
 * per event.
 */
class EditorScrollCostTest {

  @Example
  void wheelingASidewaysScrolledEditorFindsTheLongestLineOnce() {
    var text = new StringBuilder();
    for (int i = 0; i < 2000; i++) {
      text.append("line ").append(i).append(' ').append("x".repeat(200)).append('\n');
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
    var app = Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
    app.key("end").settle();
    var area = app.interaction().areas().values().iterator().next();
    assertThat(area.scrollX()).as("scrolled sideways to the caret").isPositive();
    int before = Editors.longestScans;
    for (int i = 0; i < 20; i++) {
      app.scroll(300, 150, 40);
    }
    assertThat(Editors.longestScans - before).isZero();
  }

  /**
   * Scrolled past the end of a long row, the row draws as empty, not as a substring out of its
   * bounds.
   */
  @Example
  void aLongRowScrolledPastItsEndDraws() {
    var text = "y".repeat(Editors.LONG_ROW + 100) + "\n" + "x".repeat(Editors.LONG_ROW * 5);
    Program<String, String> program =
        Program.of(
            text,
            Cmd.none(),
            (s, ui) ->
                Ui.<String>of()
                    .column(Ui.<String>of().editor(s, t -> t).autofocus(true).grow(1))
                    .grow(1),
            (s, m) -> Next.of(m));
    var app = Headless.start(program, Size.of(600, 300), Trees.TEXT, Platform.MAC).settle();
    app.key("mod-down").key("end").settle();
    var area = app.interaction().areas().values().iterator().next();
    assertThat(area.scrollX())
        .as("scrolled past the first row's end")
        .isGreaterThan(Editors.LONG_ROW * 2f);
    var rows = app.overlay().editors().values().iterator().next().rows();
    assertThat(rows).extracting(Interaction.Row::text).contains("");
  }

  @Property
  void theLongestLineIsTheWidestLineExpanded(
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\t', to = '\n') String text,
      @ForAll boolean rope) {
    var lines = rope ? Lines.of(Rope.of(text)) : Lines.of(text);
    int widest = 0;
    for (int i = 0; i < lines.count(); i++) {
      widest = Math.max(widest, Lines.expand(lines.line(i)).length());
    }
    assertThat(Editors.longest(lines)).isEqualTo(widest);
  }
}
