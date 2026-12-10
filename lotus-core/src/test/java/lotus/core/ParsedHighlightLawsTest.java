package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Rope;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * An editor coloured by a {@link Highlighter.Parsed}: the colours of the text it read are its own,
 * and through an edit typed since, lines before the edit keep theirs, lines after it keep the
 * colours of the lines they were, and edited lines are cut to their length.
 */
class ParsedHighlightLawsTest {

  static final Style UPPER = Style.empty().color(Color.hex(0x0000FF));

  /** Colours each run of capitals of one read text, the whole text at once. */
  record Capitals(Rope text) implements Highlighter.Parsed {
    @Override
    public List<Line> lines(int first, int last) {
      var out = new ArrayList<Line>();
      for (int l = first; l <= last; l++) {
        var s = text.subSequence(text.lineStart(l), text.lineEnd(l)).toString();
        var tokens = new ArrayList<Token>();
        for (int i = 0; i < s.length(); ) {
          int j = i;
          while (j < s.length() && Character.isUpperCase(s.charAt(j))) {
            j++;
          }
          if (j > i) {
            tokens.add(new Token(i, j, UPPER));
            i = j;
          } else {
            i++;
          }
        }
        out.add(new Line(tokens, START));
      }
      return out;
    }

    @Override
    public Highlighter fallback() {
      return Highlighter.NONE;
    }
  }

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("aB C\n").ofMaxLength(80);
  }

  @Provide
  Arbitrary<String> inserts() {
    return Arbitraries.strings().withChars("xY\n").ofMaxLength(6);
  }

  @Property
  void theTextItReadIsColouredByItsOwnLines(
      @ForAll("texts") String s, @ForAll int a, @ForAll int b) {
    var text = Rope.of(s);
    var p = new Capitals(text);
    int lines = text.lineCount();
    int first = Math.floorMod(a, lines);
    int last = first + Math.floorMod(b, lines - first);
    var editor = new Object();
    assertThat(Highlights.rows(editor, p, Lines.of(text), first, last))
        .isEqualTo(p.lines(first, last));
    assertThat(Highlights.rows(editor, p, Lines.of(text), 0, lines - 1))
        .isEqualTo(p.lines(0, lines - 1));
  }

  @Property
  void throughAnEditLinesAroundItKeepTheirColoursAndEditedLinesAreCut(
      @ForAll("texts") String s,
      @ForAll int where,
      @ForAll int length,
      @ForAll("inserts") String typed) {
    var was = Rope.of(s);
    int at = Math.floorMod(where, was.length() + 1);
    int to = Math.min(was.length(), at + Math.floorMod(length, 4));
    var now = was.replace(at, to, Rope.of(typed));
    var p = new Capitals(was);
    var changed = Lines.changed(was, now);
    var lines = Lines.of(now);
    var rows = Highlights.rows(new Object(), p, lines, 0, now.lineCount() - 1);
    assertThat(rows).hasSize(now.lineCount());
    for (int l = 0; l < now.lineCount(); l++) {
      var tokens = rows.get(l).tokens();
      if (l < changed.first()) {
        assertThat(tokens).isEqualTo(p.lines(l, l).getFirst().tokens());
      } else if (l > changed.last()) {
        assertThat(tokens)
            .isEqualTo(p.lines(l - changed.shift(), l - changed.shift()).getFirst().tokens());
      }
      int size = lines.end(l) - lines.start(l);
      for (int i = 0; i < tokens.size(); i++) {
        assertThat(tokens.get(i).end()).isLessThanOrEqualTo(size);
        assertThat(tokens.get(i).start()).isLessThan(tokens.get(i).end());
        if (i > 0) {
          assertThat(tokens.get(i).start()).isGreaterThanOrEqualTo(tokens.get(i - 1).end());
        }
      }
    }
  }

  @Property
  void aWindowAskedAgainOrMovedGivesTheSameLines(
      @ForAll("texts") String s, @ForAll int a, @ForAll int b) {
    var text = Rope.of(s);
    var p = new Capitals(text);
    int lines = text.lineCount();
    int first = Math.floorMod(a, lines);
    int last = first + Math.floorMod(b, lines - first);
    var editor = new Object();
    Highlights.rows(editor, p, Lines.of(text), 0, last);
    assertThat(Highlights.rows(editor, p, Lines.of(text), first, last))
        .isEqualTo(p.lines(first, last));
  }
}
