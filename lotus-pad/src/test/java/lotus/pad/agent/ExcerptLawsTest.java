package lotus.pad.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A read tool's output read back as the file's numbered lines. */
class ExcerptLawsTest {

  @Property
  void renderThenParseGivesTheLinesBack(
      @ForAll("lines") List<Excerpt.Line> lines, @ForAll("separators") char separator) {
    var parsed = Excerpt.parse(Excerpt.render(lines, separator));
    assertThat(parsed).isPresent();
    assertThat(parsed.get().lines()).isEqualTo(lines);
    assertThat(parsed.get().rest()).isEmpty();
  }

  @Example
  void whatFollowsTheLinesIsKeptApart() {
    var parsed =
        Excerpt.parse("     1\tone\n     2\ttwo\n[Lines 1-2 of 9 shown. Read on with offset 3.]\n")
            .orElseThrow();
    assertThat(parsed.text()).isEqualTo("one\ntwo");
    assertThat(parsed.rest()).isEqualTo("[Lines 1-2 of 9 shown. Read on with offset 3.]");
  }

  @Example
  void outputThatIsNotNumberedIsNoExcerpt() {
    assertThat(Excerpt.parse("Error: no file A.java")).isEmpty();
    assertThat(Excerpt.parse("")).isEmpty();
  }

  @Provide
  Arbitrary<List<Excerpt.Line>> lines() {
    var line =
        Combinators.combine(
                Arbitraries.integers().between(1, 999_999),
                Arbitraries.strings()
                    .withCharRange(' ', '~')
                    .withChars('\t', '→', 'é')
                    .ofMaxLength(40))
            .as(Excerpt.Line::new);
    return line.list().ofMinSize(1).ofMaxSize(20);
  }

  @Provide
  Arbitrary<Character> separators() {
    return Arbitraries.of('\t', '→');
  }
}
