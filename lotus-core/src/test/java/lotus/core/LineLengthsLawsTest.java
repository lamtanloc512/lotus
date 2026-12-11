package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.Rope;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.CharRange;

/** Line lengths carried across edits ({@link LineLengths}). */
class LineLengthsLawsTest {

  /** Replace {@code length} characters at {@code at} (a fraction of the text) with {@code with}. */
  record Edit(double at, int length, String with) {
    Rope on(Rope text) {
      int from = (int) (at * text.length());
      return text.replace(from, Math.min(text.length(), from + length), Rope.of(with));
    }
  }

  @Provide
  Arbitrary<List<Edit>> edits() {
    var with = Arbitraries.strings().withChars("ab\t\n").ofMaxLength(30);
    return Combinators.combine(
            Arbitraries.doubles().between(0, 1), Arbitraries.integers().between(0, 40), with)
        .as(Edit::new)
        .list()
        .ofMinSize(1)
        .ofMaxSize(8);
  }

  @Property(tries = 500)
  void lengthsCarriedAcrossEditsAreTheLengthsCountedAnew(
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\t', to = '\n') String text,
      @ForAll("edits") List<Edit> edits) {
    var rope = Rope.of(text);
    var lengths = LineLengths.of(rope);
    for (var edit : edits) {
      rope = edit.on(rope);
      lengths = lengths.edited(rope);
      assertThat(lengths).isEqualTo(LineLengths.of(rope));
      assertThat(lengths.longest()).isEqualTo(Editors.longest(Lines.of(rope.toString())));
    }
  }

  @Property
  void theCountsAreTheLinesAndTheLongestIsTheWidestExpanded(
      @ForAll @CharRange(from = 'a', to = 'c') @CharRange(from = '\t', to = '\n') String text) {
    var lines = Lines.of(text);
    var lengths = LineLengths.of(text);
    int widest = 0;
    int counted = 0;
    for (int i = 0; i < lines.count(); i++) {
      widest = Math.max(widest, Lines.expand(lines.line(i)).length());
    }
    for (int length = 0; length <= widest; length++) {
      counted += lengths.count(length);
    }
    assertThat(lengths.longest()).isEqualTo(widest);
    assertThat(counted).isEqualTo(lines.count());
  }
}
