package lotus.syntax;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Laws of {@link TextChecks}: the stripped source keeps every byte's place, a pattern with no
 * predicate holds for any text, and each {@code not-} form is the opposite of its own.
 */
class TextChecksLawsTest {

  private static final List<String> PATTERNS =
      List.of(
          "(identifier) @variable",
          "((identifier) @c (#match? @c \"^[A-Z_]+$\"))",
          "((identifier) @c (#not-match? @c \"^[A-Z_]+$\"))",
          "((identifier) @c (#eq? @c \"this\"))",
          "((identifier) @c (#not-eq? @c \"this\"))",
          "((identifier) @c (#any-of? @c \"a\" \"é\" \"this\"))",
          "((identifier) @c (#not-any-of? @c \"a\" \"é\" \"this\"))",
          "; a comment ü\n(string) @string");

  record Source(String text, int[] starts, int[] ends, List<String> patterns) {}

  @Provide
  Arbitrary<Source> sources() {
    return Arbitraries.of(PATTERNS)
        .list()
        .ofMinSize(1)
        .ofMaxSize(8)
        .map(ps -> {
          var text = new StringBuilder();
          var starts = new int[ps.size()];
          var ends = new int[ps.size()];
          for (int i = 0; i < ps.size(); i++) {
            starts[i] = text.toString().getBytes(StandardCharsets.UTF_8).length;
            text.append(ps.get(i));
            ends[i] = text.toString().getBytes(StandardCharsets.UTF_8).length;
            text.append('\n');
          }
          return new Source(text.toString(), starts, ends, ps);
        });
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.of("this", "a", "é", "MAX", "Max", "x_1", "");
  }

  @Property
  void theStrippedSourceKeepsEveryBytesPlaceAndNoTextPredicate(@ForAll("sources") Source s) {
    var checks = TextChecks.read(s.text(), s.starts(), s.ends());
    var before = s.text().getBytes(StandardCharsets.UTF_8);
    var after = checks.stripped().getBytes(StandardCharsets.UTF_8);
    assertThat(after).hasSize(before.length);
    for (int i = 0; i < before.length; i++) {
      assertThat(after[i] == '\n').isEqualTo(before[i] == '\n');
    }
    assertThat(checks.stripped()).doesNotContain("#match?", "#eq?", "#any-of?", "#not-");
  }

  @Property
  void aPatternWithNoPredicateHoldsForAnyText(
      @ForAll("sources") Source s, @ForAll("words") String word) {
    var checks = TextChecks.read(s.text(), s.starts(), s.ends());
    for (int i = 0; i < s.patterns().size(); i++) {
      if (!s.patterns().get(i).contains("#")) {
        assertThat(checks.any(i)).isFalse();
        assertThat(checks.holds(i, c -> List.of(word))).isTrue();
      }
    }
  }

  @Property
  void eachNotFormIsTheOppositeOfItsOwn(@ForAll("words") String word) {
    var source = new ArrayList<>(PATTERNS.subList(1, 7));
    var text = String.join("\n", source) + "\n";
    var starts = new int[source.size()];
    var ends = new int[source.size()];
    int at = 0;
    for (int i = 0; i < source.size(); i++) {
      starts[i] = at;
      at += source.get(i).getBytes(StandardCharsets.UTF_8).length;
      ends[i] = at;
      at++;
    }
    var checks = TextChecks.read(text, starts, ends);
    for (int i = 0; i < source.size(); i += 2) {
      boolean yes = checks.holds(i, c -> List.of(word));
      boolean no = checks.holds(i + 1, c -> List.of(word));
      assertThat(no).isEqualTo(!yes);
    }
    assertThat(checks.holds(0, c -> List.of(word))).isEqualTo(word.matches("^[A-Z_]+$"));
    assertThat(checks.holds(2, c -> List.of(word))).isEqualTo(word.equals("this"));
    assertThat(checks.holds(4, c -> List.of(word)))
        .isEqualTo(List.of("a", "é", "this").contains(word));
  }
}
