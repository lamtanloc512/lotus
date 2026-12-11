package lotus.studio.domain.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.quickopen.Globs;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The project search's pure part: hits with their lines and previews, the page's states, and the
 * file filters and size limit of ADR 0117.
 */
class ProjectSearchRulesTest {

  private static final Search.Find AB = new Search.Find("ab", Search.Options.DEFAULT);

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab \n\t").ofMaxLength(400);
  }

  private static <T> T ok(Result<T> r) {
    return ((Result.Ok<T>) r).value();
  }

  /**
   * Law: the hits are Search.all's ranges, each on the line holding its start, and its preview
   * shows the matched text.
   */
  @Property
  void hitsAreTheMatchesOnTheirLines(@ForAll("texts") String text) {
    var hits = ok(ProjectSearchRules.hits(text, AB, 1000));
    var ranges = ok(Search.all(text, AB, 1000));
    assertThat(hits).extracting(Hit::range).isEqualTo(ranges);
    for (var h : hits) {
      int line =
          1 + (int) text.substring(0, h.range().start()).chars().filter(c -> c == '\n').count();
      assertThat(h.line()).isEqualTo(line);
      assertThat(h.preview().substring(h.from(), h.to()))
          .isEqualTo(text.substring(h.range().start(), h.range().end()));
    }
  }

  /** Law: matches for an older generation, or its end, change nothing. */
  @Property
  void olderGenerationsAreDropped(@ForAll("texts") String text) {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    s = ProjectSearchRules.asked(s, "ab", Search.Options.DEFAULT);
    int old = s.find().project().generation();
    s = ProjectSearchRules.asked(s, "abb", Search.Options.DEFAULT);
    var hits = List.of(new FileHits(Path.of("/p/a"), ok(ProjectSearchRules.hits(text, AB, 10))));
    var before = s;
    s = ProjectSearchRules.found(s, old, hits);
    s = ProjectSearchRules.ended(s, old, Result.ok(new Phase.Done(1, false)));
    assertThat(s).isEqualTo(before);
  }

  /** Law: the count is the number of hits held, and a new query drops them. */
  @Property
  void countFollowsResultsAndANewQueryDropsThem(@ForAll("texts") String text) {
    var s =
        ProjectSearchRules.asked(
            Studio.initial(Settings.DEFAULT, false, Platform.MAC), "ab", Search.Options.DEFAULT);
    int gen = s.find().project().generation();
    var one = new FileHits(Path.of("/p/a"), ok(ProjectSearchRules.hits(text, AB, 10)));
    s = ProjectSearchRules.found(s, gen, List.of(one, one));
    assertThat(s.find().project().count()).isEqualTo(2 * one.hits().size());
    s = ProjectSearchRules.asked(s, "b", Search.Options.DEFAULT);
    assertThat(s.find().project().results()).isEmpty();
    assertThat(s.find().project().count()).isZero();
    assertThat(s.find().project().generation()).isEqualTo(gen + 1);
  }

  @Example
  void aPreviewTrimsTheIndentAndCutsALongLine() {
    var text = "\t\t" + "x".repeat(50) + "ab" + "y".repeat(300);
    var h = ok(ProjectSearchRules.hits(text, AB, 10)).getFirst();
    assertThat(h.preview()).startsWith("…" + "x".repeat(30) + "ab");
    assertThat(h.preview().length()).isLessThanOrEqualTo(ProjectSearchRules.PREVIEW + 1);
    assertThat(h.range()).isEqualTo(new TextRange(52, 54));
  }

  @Example
  void replaceAllChangesOpenTabsInMemoryAndLeavesTheRestForTheDisk() {
    var open = Path.of("/p/open.txt");
    var closed = Path.of("/p/closed.txt");
    var e =
        EditorRules.opened(
            Editors.NONE, open, new Contents.Text(Rope.of("ab and ab"), "\n", "UTF-8"));
    var done = ok(ProjectSearchRules.replaceOpen(e, List.of(open, closed), AB, "X"));
    assertThat(done.files()).isEqualTo(1);
    assertThat(done.matches()).isEqualTo(2);
    assertThat(done.editors().tab(open).orElseThrow().dirty()).isTrue();
    assertThat(ProjectSearchRules.onDisk(e, List.of(open, closed))).containsExactly(closed);
  }

  @Example
  void aBadPatternFailsTheSearch() {
    var s =
        ProjectSearchRules.started(
            ProjectSearchRules.asked(
                Studio.initial(Settings.DEFAULT, false, Platform.MAC),
                "(",
                new Search.Options(true, false, false)));
    assertThat(s.find().project().phase()).isInstanceOf(Phase.Failed.class);
  }

  // ---- the file filters (ADR 0117) -------------------------------------------------------------

  private static final Path ROOT = Path.of("/work/shop");

  @Provide
  Arbitrary<List<Path>> projectFiles() {
    var name = Arbitraries.of("src", "main", "docs", "generated", "a.md", "B.java", "c.txt", "x");
    return name.list()
        .ofMinSize(1)
        .ofMaxSize(4)
        .map(l -> ROOT.resolve(String.join("/", l)))
        .list()
        .ofMaxSize(8);
  }

  @Provide
  Arbitrary<String> globLists() {
    var glob =
        Arbitraries.of(
            "src/**/*.java", "*.md", "src", "docs/**", "**/generated", "{a,c}.*", "?.txt", "x");
    return glob.list().ofMaxSize(3).map(l -> String.join(", ", l));
  }

  private static Globs globsOf(String list) {
    return ok(ProjectSearchRules.globs(list));
  }

  private static String relative(Path f) {
    return ROOT.relativize(f).toString().replace('\\', '/');
  }

  /** Law: with no globs every file is read. */
  @Property
  void noFiltersKeepEveryFile(@ForAll("projectFiles") List<Path> files) {
    assertThat(ProjectSearchRules.filtered(files, ROOT, Globs.NONE, Globs.NONE)).isEqualTo(files);
  }

  /**
   * Law: the files kept are those the includes keep (all with none) and the excludes do not, in
   * order; an excluded file never stays; filtering twice is filtering once.
   */
  @Property
  void aFileStaysWhenIncludedAndNotExcluded(
      @ForAll("projectFiles") List<Path> files,
      @ForAll("globLists") String include,
      @ForAll("globLists") String exclude) {
    var in = globsOf(include);
    var out = globsOf(exclude);
    var kept = ProjectSearchRules.filtered(files, ROOT, in, out);
    var expected =
        files.stream()
            .filter(f ->
                (in.patterns().isEmpty() || in.excludes(relative(f)))
                    && !out.excludes(relative(f)))
            .toList();
    assertThat(kept).isEqualTo(expected);
    for (var f : kept) {
      assertThat(out.excludes(relative(f))).isFalse();
    }
    assertThat(ProjectSearchRules.filtered(kept, ROOT, in, out)).isEqualTo(kept);
  }

  /** Law: a list of includes keeps the files any one of them keeps. */
  @Property
  void includesJoinAsAnyOf(
      @ForAll("projectFiles") List<Path> files,
      @ForAll("globLists") String a,
      @ForAll("globLists") String b) {
    if (a.isBlank() || b.isBlank()) {
      return;
    }
    var both = ProjectSearchRules.filtered(files, ROOT, globsOf(a + ", " + b), Globs.NONE);
    var one = ProjectSearchRules.filtered(files, ROOT, globsOf(a), Globs.NONE);
    var other = ProjectSearchRules.filtered(files, ROOT, globsOf(b), Globs.NONE);
    assertThat(both)
        .isEqualTo(files.stream().filter(f -> one.contains(f) || other.contains(f)).toList());
  }

  /** Law: a field that is not a list of globs says so and never throws. */
  @Property
  void anyFieldReadsOrSaysWhy(@ForAll String field) {
    var read = ProjectSearchRules.globs(field);
    if (read instanceof Result.Ok<Globs>(var g)) {
      assertThat(g.excludes("src/a.java")).isIn(true, false);
    }
  }

  @Example
  void globsMatchThePathFromTheFolder() {
    var files =
        List.of(
            ROOT.resolve("src/main/A.java"),
            ROOT.resolve("src/B.java"),
            ROOT.resolve("README.md"),
            ROOT.resolve("docs/guide.md"),
            ROOT.resolve("src/generated/C.java"));
    assertThat(
            ProjectSearchRules.filtered(files, ROOT, globsOf("src/**/*.java, *.md"), Globs.NONE))
        .isEqualTo(files);
    assertThat(
            ProjectSearchRules.filtered(
                files, ROOT, globsOf("src/**/*.java"), globsOf("generated")))
        .containsExactly(ROOT.resolve("src/main/A.java"), ROOT.resolve("src/B.java"));
    assertThat(ProjectSearchRules.filtered(files, ROOT, Globs.NONE, globsOf("*.md, src/main")))
        .containsExactly(ROOT.resolve("src/B.java"), ROOT.resolve("src/generated/C.java"));
    assertThat(ProjectSearchRules.globs("[z-a]").isOk()).isFalse();
  }

  /** Law: new filters are a new generation with nothing found, the query kept. */
  @Property
  void newFiltersDropWhatWasFound(@ForAll("texts") String text, @ForAll("globLists") String in) {
    var s =
        ProjectSearchRules.asked(
            Studio.initial(Settings.DEFAULT, false, Platform.MAC), "ab", Search.Options.DEFAULT);
    int gen = s.find().project().generation();
    var one = new FileHits(Path.of("/p/a"), ok(ProjectSearchRules.hits(text, AB, 10)));
    s = ProjectSearchRules.found(s, gen, List.of(one));
    var p = ProjectSearchRules.filters(s, in, "docs").find().project();
    assertThat(p.generation()).isEqualTo(gen + 1);
    assertThat(p.results()).isEmpty();
    assertThat(p.count()).isZero();
    assertThat(p.phase()).isEqualTo(new Phase.Idle());
    assertThat(p.query()).isEqualTo("ab");
    assertThat(p.include()).isEqualTo(in);
    assertThat(p.exclude()).isEqualTo("docs");
  }

  @Example
  void aFilterThatIsNotAGlobFailsTheSearchNamingTheField() {
    var s =
        ProjectSearchRules.asked(
            Studio.initial(Settings.DEFAULT, false, Platform.MAC), "ab", Search.Options.DEFAULT);
    var bad = ProjectSearchRules.started(ProjectSearchRules.filters(s, "", "[z-a]"));
    assertThat(bad.find().project().phase())
        .isEqualTo(new Phase.Failed("Files to exclude: Not a glob: [z-a]"));
    var badIn = ProjectSearchRules.started(ProjectSearchRules.filters(s, " [z-a] ", ""));
    assertThat(badIn.find().project().phase())
        .isEqualTo(new Phase.Failed("Files to include: Not a glob: [z-a]"));
    var good = ProjectSearchRules.started(ProjectSearchRules.filters(s, "src/**", "*.md"));
    assertThat(good.find().project().phase()).isEqualTo(new Phase.Searching());
  }

  @Example
  void theSizeLimitIsTheSettingInMegabytes() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(ProjectSearchRules.maxBytes(s.inUse().options())).isEqualTo(8_000_000L);
    var one = s.settings(s.settings().option("search.max_file_size", "1"));
    assertThat(ProjectSearchRules.maxBytes(one.inUse().options())).isEqualTo(1_000_000L);
  }

  @Example
  void aKeptQueryAndFiltersAreInTheFieldsWithNothingFound() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    assertThat(ProjectSearchRules.kept(s, "", "", "")).isSameAs(s);
    var p = ProjectSearchRules.kept(s, "alpha", "src/**, *.md", "**/generated").find().project();
    assertThat(p.query()).isEqualTo("alpha");
    assertThat(p.include()).isEqualTo("src/**, *.md");
    assertThat(p.exclude()).isEqualTo("**/generated");
    assertThat(p.results()).isEmpty();
    assertThat(p.phase()).isEqualTo(new Phase.Idle());
    assertThat(p.generation()).isGreaterThan(s.find().project().generation());
  }
}
