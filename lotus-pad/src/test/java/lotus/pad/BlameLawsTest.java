package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import lotus.api.Rope;
import lotus.git.Git;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Blame's pure parts: the label a line shows and where on the text it goes. */
class BlameLawsTest {

  @Provide
  Arbitrary<Git.Commit> commit() {
    var oid =
        Arbitraries.strings()
            .withChars("0123456789abcdef")
            .ofLength(40)
            .filter(o -> !o.equals("0".repeat(40)));
    var name = Arbitraries.strings().withCharRange(' ', '~').ofMinLength(1).ofMaxLength(20);
    var time = Arbitraries.longs().between(0, 4_000_000_000L).map(Instant::ofEpochSecond);
    var summary =
        Arbitraries.strings().withCharRange(' ', '~').withChars('é', '…').ofMaxLength(120);
    return Combinators.combine(oid, name, time, summary)
        .as((o, n, t, s) -> new Git.Commit(o, n, "a@b.c", t, s));
  }

  /**
   * Law: the label is one line, names the author first and never runs longer than its subject
   * allows.
   */
  @Property
  void theLabelIsOneBoundedLine(@ForAll("commit") Git.Commit c) {
    var label = Blame.label(c);
    assertThat(label).doesNotContain("\n").startsWith(c.author() + ", ");
    assertThat(label.length())
        .isLessThanOrEqualTo(c.author().length() + 2 + 10 + 3 + Blame.SUBJECT);
    if (c.summary().length() <= Blame.SUBJECT) {
      assertThat(label).endsWith(c.summary());
    }
  }

  @Example
  void aLineNotCommittedSaysSo() {
    var none =
        new Git.Commit(
            "0".repeat(40), "Not Committed Yet", "not.committed.yet", Instant.EPOCH, "x");
    assertThat(none.uncommitted()).isTrue();
    assertThat(Blame.label(none)).isEqualTo("You, not committed yet");
  }

  @Provide
  Arbitrary<String> text() {
    return Arbitraries.strings().withChars("ab \n\t").ofMaxLength(40);
  }

  /**
   * Law: the end of a line is on that line, at or after the index, at a line break or the text's
   * end.
   */
  @Property
  void theEndOfALineIsOnIt(
      @ForAll("text") String text, @ForAll @IntRange(min = -2, max = 44) int at) {
    int end = Blame.endOfLine(text, at);
    int from = Math.min(Math.max(at, 0), text.length());
    assertThat(end).isBetween(from, text.length());
    assertThat(end == text.length() || text.charAt(end) == '\n').isTrue();
    assertThat(text.substring(from, end)).doesNotContain("\n");
    assertThat(Blame.lineOf(text, end)).isEqualTo(Blame.lineOf(text, at));
  }

  /**
   * Law: the line of an index counts the line breaks before it, so the last line's number is the
   * breaks' count.
   */
  @Property
  void theLineCountsTheBreaksBefore(@ForAll("text") String text) {
    assertThat(Blame.lineOf(text, text.length()))
        .isEqualTo((int) text.chars().filter(ch -> ch == '\n').count());
    assertThat(Blame.lineOf(text, 0)).isZero();
  }

  /** Law: a rope answers the line of an index as the same text in a string does. */
  @Property
  void aRopeAnswersAsItsTextDoes(
      @ForAll("text") String text, @ForAll @IntRange(min = -2, max = 44) int at) {
    assertThat(Blame.lineOf(Rope.of(text), at)).isEqualTo(Blame.lineOf(text, at));
  }
}
