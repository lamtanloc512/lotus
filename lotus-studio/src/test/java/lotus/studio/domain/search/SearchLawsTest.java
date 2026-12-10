package lotus.studio.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Optional;
import lotus.api.Result;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link Search}: what matches, what replacing gives, and errors as values. */
class SearchLawsTest {

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("abAB \n_.").ofMaxLength(60);
  }

  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings().withChars("abAB_.").ofMinLength(1).ofMaxLength(3);
  }

  @Provide
  Arbitrary<Search.Options> options() {
    return Arbitraries.of(false, true)
        .list()
        .ofSize(2)
        .map(b -> new Search.Options(false, b.get(0), b.get(1)));
  }

  private static <T> T ok(Result<T> r) {
    assertThat(r).isInstanceOf(Result.Ok.class);
    return ((Result.Ok<T>) r).value();
  }

  /** Law: matches are in order, do not overlap, are never empty and lie in the text. */
  @Property
  void matchesAreOrderedDisjointAndInTheText(
      @ForAll("texts") String text,
      @ForAll("words") String word,
      @ForAll("options") Search.Options o) {
    var all = ok(Search.all(text, new Search.Find(word, o), 1000));
    int end = 0;
    for (var r : all) {
      assertThat(r.start()).isGreaterThanOrEqualTo(end);
      assertThat(r.end()).isGreaterThan(r.start()).isLessThanOrEqualTo(text.length());
      end = r.end();
    }
  }

  /**
   * Law: the matches of a plain find within a span are the matches in the span's own text, moved to
   * where the span starts.
   */
  @Property
  void matchesWithinASpanAreTheSpansOwn(
      @ForAll("texts") String text, @ForAll("words") String word, @ForAll int a, @ForAll int b) {
    int from = Math.floorMod(a, text.length() + 1);
    int to = from + Math.floorMod(b, text.length() - from + 1);
    var span = new TextRange(from, to);
    var within =
        ok(
            Search.all(
                text,
                new Search.Find(word, Search.Options.DEFAULT.within(Optional.of(span))),
                1000));
    var own =
        ok(
                Search.all(
                    text.substring(from, to), new Search.Find(word, Search.Options.DEFAULT), 1000))
            .stream()
            .map(r -> new TextRange(r.start() + from, r.end() + from))
            .toList();
    assertThat(within).isEqualTo(own);
  }

  /** Law: with no option on, matches are exactly where the text holds the word, ignoring case. */
  @Property
  void plainMatchesAreTheWordIgnoringCase(
      @ForAll("texts") String text, @ForAll("words") String word) {
    var all = ok(Search.all(text, new Search.Find(word, Search.Options.DEFAULT), 1000));
    var lower = text.toLowerCase(Locale.ROOT);
    var w = word.toLowerCase(Locale.ROOT);
    var expected = new ArrayList<TextRange>();
    for (int i = lower.indexOf(w); i >= 0; i = lower.indexOf(w, i + w.length())) {
      expected.add(new TextRange(i, i + w.length()));
    }
    assertThat(all).isEqualTo(expected);
  }

  /** Law: replacing every match by what it matched gives the text back, for plain words. */
  @Property
  void replacingAWordByItselfChangesNothing(
      @ForAll("texts") String text, @ForAll("words") String word) {
    var find = new Search.Find(word, new Search.Options(false, true, false));
    assertThat(ok(Search.replaceAll(text, find, word)).text()).isEqualTo(text);
  }

  /** Law: putting each replacement in its place gives replaceAll's text, and the same count. */
  @Property
  void replacementsMakeReplaceAll(
      @ForAll("texts") String text,
      @ForAll("words") String word,
      @ForAll("words") String with,
      @ForAll("options") Search.Options o) {
    var find = new Search.Find(word, o);
    var all = ok(Search.replaceAll(text, find, with));
    var each = ok(Search.replacements(text, find, with));
    var out = new StringBuilder();
    int at = 0;
    for (var r : each) {
      out.append(text, at, r.range().start()).append(r.text());
      at = r.range().end();
    }
    out.append(text.substring(at));
    assertThat(out.toString()).isEqualTo(all.text());
    assertThat(each).hasSize(all.count());
  }

  /** Law: next from a match's start is that match; previous from it is that match too. */
  @Property
  void nextAndPreviousFindEachMatch(@ForAll("texts") String text, @ForAll("words") String word) {
    var find = new Search.Find(word, Search.Options.DEFAULT);
    for (var r : ok(Search.all(text, find, 1000))) {
      assertThat(ok(Search.next(text, find, r.start()))).contains(r);
      assertThat(ok(Search.previous(text, find, r.start()))).contains(r);
    }
  }

  /** Law: an empty find matches nothing and replaces nothing. */
  @Property
  void anEmptyFindMatchesNothing(@ForAll("texts") String text) {
    assertThat(ok(Search.all(text, Search.Find.EMPTY, 1000))).isEmpty();
    assertThat(ok(Search.replaceAll(text, Search.Find.EMPTY, "x")).text()).isEqualTo(text);
  }

  @Example
  void aBadPatternIsAnErrorNotAnException() {
    var find = new Search.Find("(a", new Search.Options(true, false, false));
    assertThat(Search.all("aaa", find, 10)).isInstanceOf(Result.Err.class);
    assertThat(Search.pattern(find)).isInstanceOf(Result.Err.class);
  }

  @Example
  void wholeWordSkipsPartsOfWords() {
    var find = new Search.Find("cat", new Search.Options(false, false, true));
    assertThat(ok(Search.all("cat concat cat_ cat.", find, 10)))
        .containsExactly(new TextRange(0, 3), new TextRange(16, 19));
  }

  @Example
  void regexReplacementUsesGroups() {
    var find = new Search.Find("(\\w+)=(\\w+)", new Search.Options(true, false, false));
    assertThat(ok(Search.replaceAll("a=b c=d", find, "$2=$1")).text()).isEqualTo("b=a d=c");
  }

  @Example
  void aPatternThatBacktracksWithoutEndStops() {
    var find = new Search.Find("(.*a){12}c", new Search.Options(true, true, false));
    assertThat(Search.all("a".repeat(30), find, 10))
        .isEqualTo(Result.err("Pattern takes too long"));
  }

  @Example
  void replaceOneReplacesOnlyTheMatchAt() {
    var find = new Search.Find("ab", Search.Options.DEFAULT);
    assertThat(ok(Search.replaceOne("ab ab ab", find, new TextRange(3, 5), "X")))
        .contains("ab X ab");
    assertThat(ok(Search.replaceOne("ab ab ab", find, new TextRange(2, 4), "X"))).isEmpty();
  }
}
