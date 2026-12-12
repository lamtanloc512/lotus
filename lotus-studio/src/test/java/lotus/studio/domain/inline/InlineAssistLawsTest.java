package lotus.studio.domain.inline;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of Inline Assist's lines and answers ({@link InlineAssist}): the lines a selection
 * touches hold it, start at a line's start and end after a line break or at the text's end; a
 * selection that ends at a line's start leaves that line out; an answer is cleaned of a fence and
 * of blank lines around it, keeps its indentation and ends in a line break exactly when the lines
 * it replaces did; the prompt holds the user's words and the lines.
 */
class InlineAssistLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \t\n").ofMaxLength(60);
  }

  /** Law: the lines hold the selection and are whole lines. */
  @Property
  void theLinesHoldTheSelectionAndAreWholeLines(
      @ForAll("texts") String text,
      @ForAll @IntRange(min = -5, max = 70) int from,
      @ForAll @IntRange(min = -5, max = 70) int to) {
    var r = InlineAssist.lines(text, from, to);
    int a = Math.clamp(Math.min(from, to), 0, text.length());
    int b = Math.clamp(Math.max(from, to), 0, text.length());
    assertThat(r[0]).isBetween(0, a);
    assertThat(r[1]).isBetween(r[0], text.length());
    assertThat(r[0] == 0 || text.charAt(r[0] - 1) == '\n').isTrue();
    assertThat(r[1] == text.length() || text.charAt(r[1] - 1) == '\n').isTrue();
    boolean endsAtLineStart = b > a && text.charAt(b - 1) == '\n';
    assertThat(r[1]).isGreaterThanOrEqualTo(endsAtLineStart ? b - 1 : b);
    if (endsAtLineStart) {
      assertThat(r[1]).isEqualTo(b);
    }
  }

  @Example
  void aSelectionEndingAtALinesStartLeavesThatLineOut() {
    var text = "one\ntwo\nthree\n";
    var r = InlineAssist.lines(text, 0, 4);
    assertThat(text.substring(r[0], r[1])).isEqualTo("one\n");
    r = InlineAssist.lines(text, 5, 5);
    assertThat(text.substring(r[0], r[1])).isEqualTo("two\n");
    r = InlineAssist.lines("last", 2, 2);
    assertThat(r).containsExactly(0, 4);
  }

  /** Law: the answer loses a fence and blank lines around it, and ends as the lines did. */
  @Property
  void anAnswerIsCleanedAndEndsAsTheLinesDid(
      @ForAll("texts") String body, @ForAll boolean fenced, @ForAll boolean newline) {
    var original = newline ? "x\n" : "x";
    var answer = fenced ? "```java\n" + body + "\n```\n" : "\n\n" + body + "\n\n";
    var clean = InlineAssist.clean(answer, original);
    assertThat(clean.endsWith("\n")).isEqualTo(newline);
    assertThat(clean).doesNotContain("```");
    var core = newline ? clean.substring(0, clean.length() - 1) : clean;
    assertThat(core).isEqualTo(core.stripTrailing());
    assertThat(core.startsWith("\n")).isFalse();
  }

  @Example
  void anAnswerKeepsItsIndentation() {
    assertThat(InlineAssist.clean("\n    return 1;\n\n", "  x\n")).isEqualTo("    return 1;\n");
  }

  /** Law: the assist fits the text it began on, and no longer once its lines changed. */
  @Property
  void itFitsItsTextUntilTheLinesChange(
      @ForAll("texts") String text, @ForAll @IntRange(min = 0, max = 60) int at) {
    var p = InlineAssist.begin(Path.of("/p/a.txt"), text, at, at);
    assertThat(p.fits(text)).isTrue();
    if (!p.original().isEmpty()) {
      var changed = text.substring(0, p.start()) + "Z" + text.substring(p.start() + 1);
      assertThat(p.fits(changed)).isFalse();
      assertThat(p.fits(text.substring(0, p.start()))).isFalse();
    }
  }

  /** Law: the prompt holds the user's words, the path and the lines. */
  @Property
  void thePromptHoldsTheWordsAndTheLines(
      @ForAll("texts") String text, @ForAll @IntRange(min = 0, max = 60) int at) {
    var p = InlineAssist.begin(Path.of("/p/a.txt"), text, at, at);
    var prompt = InlineAssist.prompt("a.txt", text, p.start(), p.end(), "  rename it  ");
    assertThat(prompt)
        .contains("The user asks: rename it\n")
        .contains("a.txt")
        .contains("<selection>\n" + p.original() + "</selection>");
  }
}
