package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.EditorOptions;
import lotus.api.EditorOptions.Numbers;
import lotus.api.EditorOptions.Whitespace;
import lotus.api.Rope;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The laws of {@link Decor}: line labels and the white space shown. */
class DecorLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars(" \tab\n").ofMaxLength(80);
  }

  private static DisplayMap map(String text) {
    return DisplayMap.of(Lines.of(Rope.of(text)), List.of(), 0);
  }

  @Property
  void absoluteLabelsAreTheLineNumbers(
      @ForAll("texts") String text, @ForAll @IntRange(max = 80) int at) {
    var map = map(text);
    int caret = Math.min(at, text.length());
    var labels = Decor.labels(map, 0, map.rows() - 1, caret, Numbers.ABSOLUTE);
    for (int i = 0; i < map.rows(); i++) {
      assertThat(labels.get(i)).isEqualTo(String.valueOf(i + 1));
    }
  }

  @Property
  void theCaretsLineShowsItsOwnNumberInEveryMode(
      @ForAll("texts") String text, @ForAll @IntRange(max = 80) int at, @ForAll Numbers mode) {
    var map = map(text);
    int caret = Math.min(at, text.length());
    int row = map.rowOf(caret);
    var labels = Decor.labels(map, 0, map.rows() - 1, caret, mode);
    assertThat(labels.get(row)).isEqualTo(String.valueOf(map.lines().lineOf(caret) + 1));
  }

  @Property
  void withoutFoldsARelativeLabelIsTheDistanceToTheCaretsLine(
      @ForAll("texts") String text, @ForAll @IntRange(max = 80) int at) {
    var map = map(text);
    int caret = Math.min(at, text.length());
    int line = map.lines().lineOf(caret);
    var labels = Decor.labels(map, 0, map.rows() - 1, caret, Numbers.RELATIVE);
    for (int i = 0; i < map.rows(); i++) {
      if (i != line) {
        assertThat(labels.get(i)).isEqualTo(String.valueOf(Math.abs(i - line)));
      }
    }
  }

  @Example
  void foldedLinesDoNotCount() {
    var text = "a\nb\nc\nd\ne\n";
    var map = DisplayMap.of(Lines.of(Rope.of(text)), List.of(new DisplayMap.Fold(1, 3)), 0);
    var labels = Decor.labels(map, 0, map.rows() - 1, 0, Numbers.RELATIVE);
    assertThat(labels).containsExactly("1", "1", "2", "3");
  }

  @Example
  void wrappedRowsAreNumberedOnlyWhenCounted() {
    var text = "aaaa aaaa aaaa\nb";
    var map = DisplayMap.of(Lines.of(Rope.of(text)), List.of(), 5);
    assertThat(Decor.labels(map, 0, map.rows() - 1, text.length(), Numbers.RELATIVE))
        .containsExactly("1", "", "", "2");
    assertThat(Decor.labels(map, 0, map.rows() - 1, text.length(), Numbers.RELATIVE_ROWS))
        .containsExactly("3", "2", "1", "2");
  }

  @Property
  void shownWhiteSpaceIsASpaceOrATab(@ForAll("texts") String text, @ForAll Whitespace mode) {
    for (int k :
        Decor.whitespace(text, 0, text.length(), mode, List.of(new TextRange(0, text.length())))) {
      assertThat(text.charAt(k)).isIn(' ', '\t');
    }
  }

  @Property
  void allShowsEveryOneNoneNoneAndTheRestSomeOfAll(
      @ForAll("texts") String text,
      @ForAll Whitespace mode,
      @ForAll @IntRange(max = 80) int a,
      @ForAll @IntRange(max = 80) int b) {
    var line = text.replace('\n', 'x');
    var all = Decor.whitespace(line, 0, line.length(), Whitespace.ALL, List.of());
    long blanks = line.chars().filter(c -> c == ' ' || c == '\t').count();
    assertThat(all).hasSize((int) blanks);
    assertThat(Decor.whitespace(line, 0, line.length(), Whitespace.NONE, List.of())).isEmpty();
    var selection =
        new TextRange(
            Math.min(Math.min(a, b), line.length()), Math.min(Math.max(a, b), line.length()));
    assertThat(all).containsAll(Decor.whitespace(line, 0, line.length(), mode, List.of(selection)));
  }

  @Property
  void aRowShowsWhatItsLineShowsWithinIt(
      @ForAll("texts") String text,
      @ForAll Whitespace mode,
      @ForAll @IntRange(max = 80) int a,
      @ForAll @IntRange(max = 80) int b,
      @ForAll @IntRange(max = 80) int c,
      @ForAll @IntRange(max = 80) int d) {
    var line = "z" + text.replace('\n', 'x') + "z";
    int start = Math.min(Math.min(a, b), line.length());
    int end = Math.min(Math.max(a, b), line.length());
    int from = Math.min(Math.min(c, d), line.length());
    int to = Math.min(Math.max(c, d), line.length());
    var selected = List.of(new TextRange(Math.min(from, end), Math.max(from, end)));
    var whole = Decor.whitespace(line, start, end, mode, selected);
    var expected = whole.stream().filter(k -> k >= from && k < to).toList();
    assertThat(Decor.whitespace(line, start, end, from, to, mode, selected))
        .containsExactlyElementsOf(expected);
  }

  @Example
  void eachModeShowsItsOwn() {
    var line = "  a b  c\td ";
    assertThat(Decor.whitespace(line, 0, line.length(), Whitespace.TRAILING, List.of()))
        .containsExactly(10);
    assertThat(Decor.whitespace(line, 0, line.length(), Whitespace.BOUNDARY, List.of()))
        .containsExactly(0, 1, 5, 6, 8, 10);
    assertThat(
            Decor.whitespace(
                line, 0, line.length(), Whitespace.SELECTION, List.of(new TextRange(3, 6))))
        .containsExactly(3, 5);
  }

  @Example
  void defaultOptionsAddNothing() {
    assertThat(EditorOptions.DEFAULT.whitespace()).isEqualTo(Whitespace.NONE);
    assertThat(EditorOptions.DEFAULT.numbers()).isEqualTo(Numbers.ABSOLUTE);
  }
}
