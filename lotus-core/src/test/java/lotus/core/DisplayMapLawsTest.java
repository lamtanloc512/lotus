package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.api.Inlay;
import lotus.api.Rope;
import lotus.api.Style;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.From;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** The laws of {@link DisplayMap} (task 1.7): text lines to rows on screen, for wrap and folds. */
class DisplayMapLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \t\n😀").ofMaxLength(80);
  }

  @Provide
  Arbitrary<List<DisplayMap.Fold>> folds() {
    return Combinators.combine(
            Arbitraries.integers().between(0, 12), Arbitraries.integers().between(1, 5))
        .as((h, n) -> new DisplayMap.Fold(h, h + n))
        .list()
        .ofMaxSize(3);
  }

  static DisplayMap map(String text, List<DisplayMap.Fold> folds, int wrap) {
    return DisplayMap.of(Lines.of(Rope.of(text)), folds, wrap);
  }

  @Property
  void withNoFoldsAndNoWrapARowIsALine(@ForAll("texts") String text) {
    var lines = Lines.of(Rope.of(text));
    var map = DisplayMap.of(lines, List.of(), 0);
    assertThat(map.identity()).isTrue();
    assertThat(map.rows()).isEqualTo(lines.count());
    for (int r = 0; r < map.rows(); r++) {
      assertThat(map.row(r)).isEqualTo(new DisplayMap.Row(r, lines.start(r), lines.end(r)));
    }
    // the general way gives the same rows: a wrap wider than any line
    assertThat(map(text, List.of(), 1000).all()).isEqualTo(map.all());
  }

  @Property
  void theRowsOfAShownLineAreTheLineAndHiddenLinesHaveNone(
      @ForAll("texts") String text,
      @ForAll("folds") List<DisplayMap.Fold> folds,
      @ForAll @IntRange(min = 0, max = 12) int wrap) {
    var map = map(text, folds, wrap);
    var lines = map.lines();
    for (int l = 0; l < lines.count(); l++) {
      boolean hidden = false;
      for (var f : map.folds()) {
        hidden |= l > f.header() && l <= f.last();
      }
      assertThat(map.hidden(l)).isEqualTo(hidden);
      var joined = new StringBuilder();
      for (var row : map.all()) {
        if (row.line() == l) {
          assertThat(row.end()).isGreaterThanOrEqualTo(row.start());
          joined.append(text, row.start(), row.end());
        }
      }
      assertThat(joined.toString()).isEqualTo(hidden ? "" : lines.line(l));
    }
  }

  @Property
  void noRowIsWiderThanTheWrapUnlessItHoldsOneCharacter(
      @ForAll("texts") String text, @ForAll @IntRange(min = 1, max = 12) int wrap) {
    var map = map(text, List.of(), wrap);
    var lines = map.lines();
    for (var row : map.all()) {
      var s = lines.line(row.line());
      int base = lines.start(row.line());
      int width =
          map.indent(row) + Lines.column(s, row.end() - base) - Lines.column(s, row.start() - base);
      int chars = Graphemes.boundaries(text.substring(row.start(), row.end())).length - 1;
      if (chars > 1) {
        assertThat(width).isLessThanOrEqualTo(wrap);
      }
      if (row.end() < lines.end(row.line())) {
        assertThat(row.end()).isGreaterThan(row.start()); // no empty row but a whole empty line
      }
    }
  }

  @Property
  void rowOfARowsStartIsThatRowAndRowsGoDownWithOffsets(
      @ForAll("texts") String text,
      @ForAll("folds") List<DisplayMap.Fold> folds,
      @ForAll @IntRange(min = 0, max = 12) int wrap) {
    var map = map(text, folds, wrap);
    for (int r = 0; r < map.rows(); r++) {
      assertThat(map.rowOf(map.row(r).start())).isEqualTo(r);
      assertThat(map.firstRow(map.row(r).line())).isLessThanOrEqualTo(r);
    }
    int before = 0;
    for (int o = 0; o <= text.length(); o++) {
      int r = map.rowOf(o);
      assertThat(r).isGreaterThanOrEqualTo(before).isBetween(0, map.rows() - 1);
      before = r;
    }
  }

  @Property
  void anOffsetComesBackFromItsRowAndColumn(
      @ForAll("texts") String text,
      @ForAll("folds") List<DisplayMap.Fold> folds,
      @ForAll @IntRange(min = 0, max = 12) int wrap) {
    var map = map(text, folds, wrap);
    var lines = map.lines();
    var bounds = new ArrayList<Integer>();
    for (int l = 0; l < lines.count(); l++) {
      if (map.hidden(l)) {
        continue;
      }
      for (int b : Graphemes.boundaries(lines.line(l))) {
        bounds.add(lines.start(l) + b);
      }
    }
    for (int o : bounds) {
      assertThat(map.offset(map.rowOf(o), map.column(o))).as("offset %d", o).isEqualTo(o);
    }
  }

  /**
   * Cutting a line carries the column along: the cuts are those found by counting each row's column
   * afresh.
   */
  @Property
  void cutsCountColumnsAsTheLineDoes(
      @ForAll("texts") String text, @ForAll @IntRange(min = 1, max = 12) int wrap) {
    var line = text.replace("\n", "");
    assertThat(DisplayMap.cuts(line, wrap)).containsExactly(cutsCountedAfresh(line, wrap));
  }

  /**
   * The cuts with each row's first column counted from the line's start, as they were found before.
   */
  private static int[] cutsCountedAfresh(String s, int wrap) {
    int hang =
        indentation(s) == s.length() ? 0 : Math.min(Lines.column(s, indentation(s)), wrap / 2);
    var out = new ArrayList<Integer>(List.of(0));
    int rowStart = 0;
    int col = 0;
    int rowCol = 0;
    int space = -1;
    int prev = 0;
    for (int b : Graphemes.boundaries(s)) {
      if (b == 0) {
        continue;
      }
      int width = b - prev == 1 && s.charAt(prev) == '\t' ? Lines.TAB - col % Lines.TAB : 1;
      while (col + width - rowCol > (rowStart == 0 ? wrap : wrap - hang) && prev > rowStart) {
        int cut = space > rowStart && space <= prev ? space : prev;
        out.add(cut);
        rowStart = cut;
        rowCol = Lines.column(s, cut);
        space = -1;
      }
      col += width;
      if (Character.isWhitespace(s.charAt(prev))
          && (b > indentation(s) || indentation(s) == s.length())) {
        space = b;
      }
      prev = b;
    }
    return out.stream().mapToInt(Integer::intValue).toArray();
  }

  /** Where the leading spaces and tabs of {@code s} end. */
  private static int indentation(String s) {
    int i = 0;
    while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t')) {
      i++;
    }
    return i;
  }

  /**
   * A line's first row is not indented; the rows it wraps onto are, by its own indentation at most
   * half the wrap, and none of a blank line's.
   */
  @Property
  void laterRowsHangUnderTheLinesIndentation(
      @ForAll("texts") String text, @ForAll @IntRange(min = 0, max = 12) int wrap) {
    var map = map(text, List.of(), wrap);
    var lines = map.lines();
    for (int r = 0; r < map.rows(); r++) {
      var row = map.row(r);
      var s = lines.line(row.line());
      int own = indentation(s) == s.length() ? 0 : Lines.column(s, indentation(s));
      int expected = wrap <= 0 || row.first(lines) ? 0 : Math.min(own, wrap / 2);
      assertThat(map.indent(r)).as("row %d of %s", r, s).isEqualTo(expected);
    }
  }

  @Example
  void aLineIsNotCutInsideItsIndentation() {
    assertThat(DisplayMap.cuts("    call(alpha, beta)", 14)).containsExactly(0, 14);
    assertThat(DisplayMap.cuts("          ", 4))
        .containsExactly(0, 4, 8); // a blank line: where full
  }

  @Example
  void aWrappedStatementStaysInsideItsBlock() {
    var map = map("    call(alpha, beta)\n", List.of(), 16);
    assertThat(map.all())
        .containsExactly(
            new DisplayMap.Row(0, 0, 16),
            new DisplayMap.Row(0, 16, 21),
            new DisplayMap.Row(1, 22, 22));
    assertThat(map.indent(1)).isEqualTo(4);
    assertThat(map.column(16)).isEqualTo(4); // the caret at the cut stands under the indent
    assertThat(map.offset(1, 0)).isEqualTo(16); // a column inside the indent is the row's start
    assertThat(map.offset(1, 6)).isEqualTo(18);
  }

  /** A proportional font's widths: 'a' half a column, a space a third, anything else one. */
  private static final DisplayMap.Widths NARROW =
      (s, start, end) ->
          switch (s.charAt(start)) {
            case 'a' -> 0.5f;
            case ' ' -> 1f / 3;
            default -> 1;
          };

  /**
   * The columns {@code s} takes from {@code start} to {@code end} with {@link #NARROW}, tabs to
   * their stops.
   */
  private static float narrowWidth(String s, int start, int end) {
    float col = 0;
    float rowCol = 0;
    int prev = 0;
    for (int b : Graphemes.boundaries(s)) {
      if (b == 0) {
        continue;
      }
      if (prev == start) {
        rowCol = col;
      }
      col +=
          b - prev == 1 && s.charAt(prev) == '\t'
              ? Lines.TAB - col % Lines.TAB
              : NARROW.of(s, prev, b);
      if (b == end) {
        return col - rowCol;
      }
      prev = b;
    }
    return 0;
  }

  /**
   * With widths, a row holds characters as wide as they are, and still none is wider than the wrap.
   */
  @Property
  void withWidthsNoRowIsWiderThanTheWrapUnlessItHoldsOneCharacter(
      @ForAll("texts") String text, @ForAll @IntRange(min = 1, max = 12) int wrap) {
    var line = text.replace("\n", "");
    int[] cuts = DisplayMap.cuts(line, wrap, NARROW);
    float hang = DisplayMap.hang(line, 0, line.length(), wrap) * NARROW.of(" ", 0, 1);
    var joined = new StringBuilder();
    for (int k = 0; k < cuts.length; k++) {
      int end = k + 1 < cuts.length ? cuts[k + 1] : line.length();
      joined.append(line, cuts[k], end);
      if (Graphemes.boundaries(line.substring(cuts[k], end)).length
          > 2) { // more than one character
        assertThat((k == 0 ? 0 : hang) + narrowWidth(line, cuts[k], end))
            .as("row %d", k)
            .isLessThanOrEqualTo(wrap + 1e-4f);
      }
    }
    assertThat(joined.toString()).isEqualTo(line);
  }

  @Example
  void narrowLettersFillARowWithWidths() {
    assertThat(DisplayMap.cuts("aaaaaaaaaaaa", 4)).containsExactly(0, 4, 8); // a column each
    assertThat(DisplayMap.cuts("aaaaaaaaaaaa", 4, NARROW))
        .containsExactly(0, 8); // half a column each
    var map =
        DisplayMap.of(
            Lines.of(Rope.of("aaaaaaaaaaaa")), List.of(), 4, List.of(), List.of(), NARROW);
    assertThat(map.rows()).isEqualTo(2);
    assertThat(map.widths()).isSameAs(NARROW);
  }

  @Example
  void aLongLineWrapsAfterItsLastSpaceThatFits() {
    var map = map("one two three four\nx", List.of(), 9);
    assertThat(map.all())
        .containsExactly(
            new DisplayMap.Row(0, 0, 8),
            new DisplayMap.Row(0, 8, 14),
            new DisplayMap.Row(0, 14, 18),
            new DisplayMap.Row(1, 19, 20));
    assertThat(map.rowOf(8))
        .isEqualTo(1); // a caret where the line is cut is on the row that begins there
    assertThat(map.rowOf(7)).isEqualTo(0);
    assertThat(map.offset(1, 3)).isEqualTo(11);
    var word = map("abcdefghij", List.of(), 4);
    assertThat(word.all())
        .extracting(DisplayMap.Row::start)
        .containsExactly(0, 4, 8); // no space: where full
  }

  @Example
  void aFoldLeavesItsHeaderAndHidesTheRest() {
    var map = map("a\nb\nc\nd\ne", List.of(new DisplayMap.Fold(1, 3)), 0);
    assertThat(map.rows()).isEqualTo(3);
    assertThat(map.all()).extracting(DisplayMap.Row::line).containsExactly(0, 1, 4);
    assertThat(map.rowOf(5)).as("in a hidden line: its header's row").isEqualTo(1);
    assertThat(map.firstRow(4)).isEqualTo(2);
  }

  /**
   * A map made from the map of the text before an edit is the map made anew: its rows, each line's
   * first row and which lines are hidden.
   */
  @Property
  void aMapMadeFromTheOneBeforeAnEditIsTheMapMadeAnew(
      @ForAll("texts") String text,
      @ForAll("texts") String typed,
      @ForAll @IntRange(max = 80) int a,
      @ForAll @IntRange(max = 80) int b,
      @ForAll("folds") List<DisplayMap.Fold> folds,
      @ForAll @IntRange(min = 0, max = 12) int wrap,
      @ForAll List<@IntRange(max = 80) Integer> hints,
      @ForAll boolean moved) {
    var was = Rope.of(text);
    int from = Math.min(Math.min(a, b), text.length());
    int to = Math.min(Math.max(a, b), text.length());
    var now = was.replace(from, to, Rope.of(typed));
    int shift = typed.length() - (to - from);
    var before = new ArrayList<Inlay>();
    var after = new ArrayList<Inlay>();
    for (int at : hints.stream().sorted().toList()) {
      if (at > text.length()) {
        continue;
      }
      before.add(Inlay.of(at, "h", Style.empty()));
      if (at < from) {
        after.add(Inlay.of(at, "h", Style.empty()));
      } else if (at >= to) {
        after.add(Inlay.of(at + shift, "h", Style.empty()));
      }
    }
    if (moved && !after.isEmpty()) {
      after.set(0, Inlay.of(after.getFirst().at(), "hh", Style.empty()));
    }
    var old = DisplayMap.of(Lines.of(was), folds, wrap, List.of(), before);
    var lines = Lines.of(now);
    var made = DisplayMap.of(old, lines, folds, wrap, List.of(), after, DisplayMap.CELLS);
    var anew = DisplayMap.of(lines, folds, wrap, List.of(), after);
    assertThat(made.all()).isEqualTo(anew.all());
    for (int l = 0; l < lines.count(); l++) {
      assertThat(made.firstRow(l)).isEqualTo(anew.firstRow(l));
      assertThat(made.hidden(l)).isEqualTo(anew.hidden(l));
    }
  }

  /**
   * With no folds, a map made from the one before an edit copies the rows around the edit: it is
   * the map made anew, over texts of many lines and a chain of edits.
   */
  @Property(tries = 300)
  void aMapWithNoFoldsMadeFromTheOneBeforeEditsIsTheMapMadeAnew(
      @ForAll @Size(max = 20) List<@From("texts") String> parts,
      @ForAll List<@IntRange(max = 400) Integer> at,
      @ForAll @IntRange(min = 1, max = 12) int wrap) {
    var rope = Rope.of(String.join("\n", parts) + "\n" + String.join("\n", parts));
    var map = DisplayMap.of(Lines.of(rope), List.of(), wrap);
    for (int i = 0; i < at.size(); i++) {
      int from = Math.min(at.get(i), rope.length());
      int to = Math.min(rope.length(), from + i % 7);
      rope = rope.replace(from, to, Rope.of(i % 3 == 0 ? "a b\n" : "ab"));
      var lines = Lines.of(rope);
      map = DisplayMap.of(map, lines, List.of(), wrap, List.of(), List.of(), DisplayMap.CELLS);
      var anew = DisplayMap.of(lines, List.of(), wrap);
      assertThat(map.all()).isEqualTo(anew.all());
      for (int l = 0; l < lines.count(); l++) {
        assertThat(map.firstRow(l)).isEqualTo(anew.firstRow(l));
      }
    }
  }
}
