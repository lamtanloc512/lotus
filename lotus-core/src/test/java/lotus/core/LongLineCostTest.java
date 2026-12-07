package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Cmd;
import lotus.api.Highlighter;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Style;
import lotus.api.Ui;
import net.jqwik.api.Example;

/**
 * A line of 300,000 characters (a minified file) costs an editor what its part on screen costs: no
 * event measures or shapes the whole line, a row draws only the columns it shows, and the
 * highlighter never lexes it.
 */
class LongLineCostTest {

  private static final String LINE = "function f(a,b){return a.map(x=>x*2)+b.length};".repeat(6250);

  /** Characters handed to the measurer, a text's length per call. */
  static final class Counting implements TextMeasurer {
    long chars;
    long calls;

    @Override
    public Size measure(String text, TextSpec spec, float maxWidth) {
      count(text);
      return Trees.TEXT.measure(text, spec, maxWidth);
    }

    @Override
    public float caretX(String text, TextSpec spec, int index) {
      count(text);
      return Trees.TEXT.caretX(text, spec, index);
    }

    @Override
    public int indexAt(String text, TextSpec spec, float x) {
      count(text);
      return Trees.TEXT.indexAt(text, spec, x);
    }

    private void count(String text) {
      chars += text.length();
      calls++;
    }
  }

  /** The longest line the highlighter was handed. */
  static final class Lexer implements Highlighter {
    int longest;

    @Override
    public Line line(String line, int state) {
      longest = Math.max(longest, line.length());
      return new Line(List.of(new Token(0, Math.min(4, line.length()), Style.empty())), state);
    }
  }

  private static Headless<String, String> editor(boolean wrap, Counting text, Lexer lexer) {
    Program<String, String> program =
        Program.of(
            "short line\n" + LINE + "\nlast line\n",
            Cmd.none(),
            (s, ui) ->
                Ui.<String>of()
                    .column(
                        Ui.<String>of()
                            .editor(s, t -> t)
                            .highlight(lexer)
                            .wrap(wrap)
                            .autofocus(true)
                            .grow(1))
                    .grow(1),
            (s, m) -> Next.of(m));
    return Headless.start(program, Size.of(800, 400), text, Platform.MAC).settle();
  }

  private static long drawn(Headless<String, String> app) {
    return app.overlay().editors().values().iterator().next().rows().stream()
        .mapToLong(r -> r.text().length())
        .sum();
  }

  @Example
  void typingAtTheEndOfALongLineMeasuresOnlyWhatShows() {
    var text = new Counting();
    var lexer = new Lexer();
    var app = editor(false, text, lexer);
    app.key("down").key("end").settle();
    long before = text.chars;
    for (int i = 0; i < 10; i++) {
      app.type("x").settle();
    }
    assertThat((text.chars - before) / 10).as("characters measured per key").isLessThan(20_000);
    assertThat(drawn(app)).as("characters drawn").isLessThan(1_000);
    assertThat(app.overlay().editors().values().iterator().next().rows().get(1).x())
        .as("the long row is drawn from the column the editor shows")
        .isPositive();
    assertThat(lexer.longest)
        .as("the long line is never lexed")
        .isLessThanOrEqualTo(Highlights.LONG_LINE);
  }

  @Example
  void aWrappedLongLineMeasuresOnlyItsRowsOnScreen() {
    var text = new Counting();
    var lexer = new Lexer();
    var app = editor(true, text, lexer);
    app.key("down").settle();
    long before = text.chars;
    for (int i = 0; i < 10; i++) {
      app.type("x").settle();
      app.scroll(300, 200, 120);
    }
    assertThat((text.chars - before) / 10)
        .as("characters measured per key and wheel")
        .isLessThan(20_000);
    assertThat(drawn(app)).as("characters drawn").isLessThan(4_000);
    assertThat(lexer.longest)
        .as("the long line is never lexed")
        .isLessThanOrEqualTo(Highlights.LONG_LINE);
  }
}
