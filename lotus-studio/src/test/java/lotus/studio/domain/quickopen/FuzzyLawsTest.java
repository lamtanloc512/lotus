package lotus.studio.domain.quickopen;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * {@link Fuzzy}: a file matches when its path holds the typed letters in order, ignoring case; a
 * file named as typed ranks first; narrowing equals matching again; marks spell the query.
 */
class FuzzyLawsTest {

  private static final Path ROOT = Path.of("/project");

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings()
        .withChars("abcABC.xyz_")
        .ofMinLength(1)
        .ofMaxLength(8)
        .filter(n -> !n.startsWith("."));
  }

  @Provide
  Arbitrary<List<String>> paths() {
    var folder = Arbitraries.of("src", "Main", "a", "deep", "Cab");
    var path =
        names()
            .flatMap(n -> folder.list().ofMaxSize(3).map(fs -> String.join("/", fs) + "/" + n))
            .map(p -> p.startsWith("/") ? p.substring(1) : p);
    return path.list().ofMinSize(1).ofMaxSize(30);
  }

  @Provide
  Arbitrary<String> queries() {
    return Arbitraries.strings().withChars("abcABCxyz./").ofMaxLength(5);
  }

  private static FileIndex index(List<String> relative) {
    return FileIndex.of(ROOT, relative.stream().map(ROOT::resolve).toList(), FileIndex.LIMIT);
  }

  private static boolean inOrder(String in, String q) {
    int j = 0;
    for (int i = 0; i < in.length() && j < q.length(); i++) {
      if (in.charAt(i) == q.charAt(j)) {
        j++;
      }
    }
    return j == q.length();
  }

  /** Law: a file matches exactly when its relative path holds the query's letters in order. */
  @Property
  void aFileMatchesWhenItsPathHoldsTheLettersInOrder(
      @ForAll("paths") List<String> paths, @ForAll("queries") String typed) {
    var index = index(paths);
    var q = Fuzzy.query(typed);
    var matched = Fuzzy.filter(index.files(), q);
    for (var f : index.files()) {
      var rel = ROOT.relativize(f.path()).toString().toLowerCase(Locale.ROOT);
      assertThat(matched.contains(f)).isEqualTo(inOrder(rel, q));
    }
  }

  /** Law: a file whose name is the query, in any case, ranks first. */
  @Property
  void aFileNamedAsTypedRanksFirst(
      @ForAll("paths") List<String> paths, @ForAll("names") String name) {
    var all = new ArrayList<>(paths);
    all.add("deep/deep/deep/" + name);
    var index = index(all);
    var q = Fuzzy.query(name.toUpperCase(Locale.ROOT));
    var ranked = Fuzzy.ranked(Fuzzy.filter(index.files(), q), q, QuickOpen.MAX);
    assertThat(ranked.getFirst().getFileName().toString().toLowerCase(Locale.ROOT)).isEqualTo(q);
  }

  /** Law: upper and lower case match and rank the same. */
  @Property
  void caseDoesNotMatter(@ForAll("paths") List<String> paths, @ForAll("queries") String typed) {
    var index = index(paths);
    var lower = Fuzzy.query(typed.toLowerCase(Locale.ROOT));
    var upper = Fuzzy.query(typed.toUpperCase(Locale.ROOT));
    assertThat(Fuzzy.ranked(Fuzzy.filter(index.files(), upper), upper, QuickOpen.MAX))
        .isEqualTo(Fuzzy.ranked(Fuzzy.filter(index.files(), lower), lower, QuickOpen.MAX));
  }

  /** Law: narrowing the matches of a query by a longer one gives the longer one's matches. */
  @Property
  void narrowingEqualsMatchingAgain(
      @ForAll("paths") List<String> paths,
      @ForAll("queries") String first,
      @ForAll("queries") String more) {
    var index = index(paths);
    var q = Fuzzy.query(first);
    var longer = Fuzzy.query(first + more);
    var narrowed = Fuzzy.filter(Fuzzy.filter(index.files(), q), longer);
    if (longer.startsWith(q)) {
      assertThat(narrowed).isEqualTo(Fuzzy.filter(index.files(), longer));
    }
  }

  /** Law: the marks lie in the name, in order, apart, and spell the query when they exist. */
  @Property
  void marksSpellTheQuery(@ForAll("names") String name, @ForAll("queries") String typed) {
    var spans = Fuzzy.marks(name, typed);
    var marked = new StringBuilder();
    int at = 0;
    for (var s : spans) {
      assertThat(s.from()).isGreaterThanOrEqualTo(at);
      assertThat(s.to()).isGreaterThan(s.from()).isLessThanOrEqualTo(name.length());
      marked.append(name, s.from(), s.to());
      at = s.to() + 1;
    }
    if (!spans.isEmpty()) {
      assertThat(marked.toString().toLowerCase(Locale.ROOT)).isEqualTo(Fuzzy.query(typed));
    }
    if (inOrder(name.toLowerCase(Locale.ROOT), Fuzzy.query(typed))
        && !Fuzzy.query(typed).isEmpty()) {
      assertThat(spans).isNotEmpty();
    }
  }

  @Example
  void theNameBeatsTheFolders() {
    var index = index(List.of("quick/open/Readme.md", "src/QuickOpen.java", "QuickOpenTests.java"));
    var q = Fuzzy.query("quickopen");
    assertThat(Fuzzy.ranked(Fuzzy.filter(index.files(), q), q, 10))
        .containsExactly(
            ROOT.resolve("src/QuickOpen.java"),
            ROOT.resolve("QuickOpenTests.java"),
            ROOT.resolve("quick/open/Readme.md"));
    assertThat(Fuzzy.marks("QuickOpen.java", "qo"))
        .containsExactly(new Fuzzy.Span(0, 1), new Fuzzy.Span(5, 6));
  }
}
