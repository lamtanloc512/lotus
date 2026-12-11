package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.Git;
import lotus.kit.Theme;
import lotus.pad.files.Globs;
import lotus.pad.lsp.Lsp;
import lotus.pad.text.Search;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Find and replace across the project: matches with their lines, replacements as edits, the sidebar
 * page.
 */
class ProjectSearchTest {

  @Provide
  Arbitrary<String> texts() {
    var piece =
        Arbitraries.of("ab", "aB", "x", " ", "\n", "\r\n", "\r", "\t", "ab_ab", "é", "😀", "$1");
    var body = piece.list().ofMaxSize(30).map(l -> String.join("", l));
    return Arbitraries.oneOf(body, body.map(b -> "﻿" + b));
  }

  @Provide
  Arbitrary<Search.Find> finds() {
    var text =
        Arbitraries.of("ab", "a", "b\n?", "x|ab", "(a)(b)", "\\s+", "😀", "\\r|\\n", "\\n", "\\R");
    var bool = Arbitraries.of(true, false);
    return Combinators.combine(text, bool, bool, bool)
        .as((t, regex, cas, word) ->
            new Search.Find(t, new Search.Options(regex, cas, word, Optional.empty())));
  }

  @Provide
  Arbitrary<String> withs() {
    return Arbitraries.of("", "Z", "$1-$2", "\\$", "line\nbreak", "$0$0");
  }

  /** Law: putting each replacement in gives replaceAll's text. */
  @Property
  void replacementsMakeReplaceAll(
      @ForAll("texts") String text,
      @ForAll("finds") Search.Find find,
      @ForAll("withs") String with) {
    var all = Search.replaceAll(text, find, with);
    var each = Search.replacements(text, find, safe(find, with));
    if (all.isOk() && each.isOk()) {
      var out = new StringBuilder();
      int at = 0;
      for (var r : ((Result.Ok<List<Search.Replacement>>) each).value()) {
        out.append(text, at, r.range().start()).append(r.text());
        at = r.range().end();
      }
      out.append(text.substring(at));
      var expected = Search.replaceAll(text, find, safe(find, with));
      assertThat(out.toString()).isEqualTo(((Result.Ok<Search.Replaced>) expected).value().text());
    }
  }

  /** A regex replacement naming a group the pattern lacks is an error; one it has is not. */
  private static String safe(Search.Find find, String with) {
    return find.options().regex() && find.text().equals("(a)(b)")
        ? with
        : with.replace("$1-$2", "x").replace("$0$0", "$0");
  }

  /**
   * Law: the edits, applied as a server's edit is applied, give replaceAll's text, whatever the
   * line ends.
   */
  @Property
  void editsApplyAsReplaceAll(
      @ForAll("texts") String text,
      @ForAll("finds") Search.Find find,
      @ForAll("withs") String with) {
    var w = safe(find, with);
    var all = Search.replaceAll(text, find, w);
    var edits = ProjectSearch.edits(text, find, w);
    assertThat(edits.isOk()).isEqualTo(all.isOk());
    if (all.isOk()) {
      var applied = Lsp.apply(text, ((Result.Ok<List<Lsp.Edit>>) edits).value());
      assertThat(applied).isEqualTo(((Result.Ok<Search.Replaced>) all).value().text());
    }
  }

  /** Law: a hit's position names its range, and its preview shows what it matched on its line. */
  @Property
  void hitsKnowTheirLineAndShowTheMatch(
      @ForAll("texts") String text, @ForAll("finds") Search.Find find) {
    var hits = ProjectSearch.hits(text, find, 1000);
    if (!hits.isOk()) {
      return;
    }
    for (var h : ((Result.Ok<List<ProjectSearch.Hit>>) hits).value()) {
      int i = h.range().start();
      boolean inBreak =
          i > 0 && i < text.length() && text.charAt(i - 1) == '\r' && text.charAt(i) == '\n';
      // a position names the index, but for one between CR and LF, which is its line's end
      assertThat(Lsp.index(text, h.start())).isEqualTo(inBreak ? i - 1 : i);
      var matched = text.substring(h.range().start(), h.range().end());
      var shown = h.preview().substring(h.from(), h.to());
      assertThat(matched).startsWith(shown);
      assertThat(shown).doesNotContain("\n", "\r");
      if (h.to() - h.from() < matched.length()) { // cut at its line's end
        assertThat(matched.charAt(shown.length())).isIn('\n', '\r');
      }
    }
  }

  @Example
  void previewsTrimTheIndentAndCutLongLines() {
    var text = "first\n\t\tlet value = 1;\n" + "x".repeat(200) + "needle" + "y".repeat(300);
    var find = new Search.Find("value", Search.Options.DEFAULT);
    var h =
        ((Result.Ok<List<ProjectSearch.Hit>>) ProjectSearch.hits(text, find, 10))
            .value()
            .getFirst();
    assertThat(h.start()).isEqualTo(new Lsp.Pos(1, 6));
    assertThat(h.preview()).isEqualTo("let value = 1;");
    var far =
        ((Result.Ok<List<ProjectSearch.Hit>>)
                ProjectSearch.hits(text, new Search.Find("needle", Search.Options.DEFAULT), 10))
            .value()
            .getFirst();
    assertThat(far.preview()).startsWith("…x").hasSizeLessThan(ProjectSearch.PREVIEW + 2);
    assertThat(far.preview().substring(far.from(), far.to())).isEqualTo("needle");
  }

  // ---- the file filters -------------------------------------------------------------------------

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
    return ((Result.Ok<Globs>) ProjectSearch.globs(list)).value();
  }

  /** Law: with no globs every file is read. */
  @Property
  void noFiltersKeepEveryFile(@ForAll("projectFiles") List<Path> files) {
    assertThat(ProjectSearch.filtered(files, ROOT, Globs.NONE, Globs.NONE)).isEqualTo(files);
  }

  /**
   * Law: the files kept are those the includes keep (all with none) and the excludes do not, in
   * order; an excluded file never stays.
   */
  @Property
  void aFileStaysWhenIncludedAndNotExcluded(
      @ForAll("projectFiles") List<Path> files,
      @ForAll("globLists") String include,
      @ForAll("globLists") String exclude) {
    var in = globsOf(include);
    var out = globsOf(exclude);
    var kept = ProjectSearch.filtered(files, ROOT, in, out);
    var expected =
        files.stream()
            .filter(f -> {
              var rel = ROOT.relativize(f).toString().replace('\\', '/');
              return (in.patterns().isEmpty() || in.excludes(rel)) && !out.excludes(rel);
            })
            .toList();
    assertThat(kept).isEqualTo(expected);
    for (var f : kept) {
      assertThat(out.excludes(ROOT.relativize(f).toString().replace('\\', '/'))).isFalse();
    }
    assertThat(ProjectSearch.filtered(kept, ROOT, in, out)).isEqualTo(kept);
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
    var both = ProjectSearch.filtered(files, ROOT, globsOf(a + ", " + b), Globs.NONE);
    var one = ProjectSearch.filtered(files, ROOT, globsOf(a), Globs.NONE);
    var other = ProjectSearch.filtered(files, ROOT, globsOf(b), Globs.NONE);
    assertThat(both)
        .isEqualTo(files.stream().filter(f -> one.contains(f) || other.contains(f)).toList());
  }

  /** Law: a field that is not a list of globs says so and never throws. */
  @Property
  void anyFieldReadsOrSaysWhy(@ForAll String field) {
    var read = ProjectSearch.globs(field);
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
    assertThat(ProjectSearch.filtered(files, ROOT, globsOf("src/**/*.java, *.md"), Globs.NONE))
        .isEqualTo(files);
    assertThat(ProjectSearch.filtered(files, ROOT, globsOf("src/**/*.java"), globsOf("generated")))
        .containsExactly(ROOT.resolve("src/main/A.java"), ROOT.resolve("src/B.java"));
    assertThat(ProjectSearch.filtered(files, ROOT, Globs.NONE, globsOf("*.md, src/main")))
        .containsExactly(ROOT.resolve("src/B.java"), ROOT.resolve("src/generated/C.java"));
    assertThat(ProjectSearch.globs("[z-a]").isOk()).isFalse();
  }

  // ---- in the app -------------------------------------------------------------------------------

  private Path root;

  @BeforeTry
  void folder() throws IOException {
    root = Files.createTempDirectory("project-search");
    Files.writeString(root.resolve("a.txt"), "alpha\nbeta alpha\n");
    Files.createDirectories(root.resolve("src"));
    Files.writeString(root.resolve("src/b.txt"), "gamma\r\nALPHA\r\n");
    Files.writeString(root.resolve("c.txt"), "nothing here\n");
    Files.write(root.resolve("d.bin"), new byte[] {'a', 'l', 'p', 'h', 'a', 0, 1});
  }

  @AfterTry
  void clean() throws IOException {
    try (var files = Files.walk(root)) {
      for (var p : files.sorted(Comparator.reverseOrder()).toList()) {
        Files.deleteIfExists(p);
      }
    }
  }

  private Headless<Pad.Model, Pad.Msg> pad() {
    return Headless.start(
            Lotuspad.program(root, Theme.light()),
            Size.of(1200, 800),
            TextMeasurer.monospace(),
            Platform.MAC)
        .send(new Harness.ShowView(Harness.View.EDITOR))
        .settle();
  }

  private static ProjectSearch.State state(Headless<Pad.Model, Pad.Msg> app) {
    return ProjectSearch.state(app.state());
  }

  private static Headless<Pad.Model, Pad.Msg> search(
      Headless<Pad.Model, Pad.Msg> app, String query) {
    app.send(new ProjectSearch.Query(query)).send(new ProjectSearch.Run()).settle();
    return app;
  }

  @Example
  void theKeyShowsThePageAndMatchesArriveByFile() {
    var app = pad();
    app.key("mod-shift-f").settle();
    assertThat(state(app).shown()).isTrue();
    assertThat(app.dump()).contains("Search", "Replace All");
    app.type("alpha").settle();
    app.key("enter").settle();
    var s = state(app);
    assertThat(s.phase()).isInstanceOf(ProjectSearch.Done.class);
    assertThat(s.results())
        .extracting(f -> root.relativize(f.file()).toString().replace('\\', '/'))
        .containsExactlyInAnyOrder("a.txt", "src/b.txt"); // not the binary
    assertThat(s.count()).isEqualTo(3);
    assertThat(app.dump())
        .contains("3 results in 2 files", "text \"beta \"", "text \"alpha\""); // the match apart
    // a click on a match opens the file with the match selected
    var b = s.results().stream().filter(f -> f.file().endsWith("b.txt")).findFirst().orElseThrow();
    app.send(
            new Code.GoTo(
                b.file(), new Lsp.Span(b.hits().getFirst().start(), b.hits().getFirst().end())))
        .settle();
    var d = app.state().doc().orElseThrow();
    assertThat(d.path()).contains(b.file());
    assertThat(d.text().toString().substring(d.caret().start(), d.caret().end()))
        .isEqualTo("ALPHA");
    // the options run it again
    app.send(new ProjectSearch.Toggle(FindBar.Option.MATCH_CASE)).settle();
    assertThat(state(app).count()).isEqualTo(2);
    // Files and Git hide it
    app.send(new GitPanel.Show(false)).settle();
    assertThat(state(app).shown()).isFalse();
  }

  @Example
  void aBadPatternSaysWhyAndAnEmptyQueryShowsNothing() {
    var app = pad();
    app.send(new ProjectSearch.Show())
        .send(new ProjectSearch.Toggle(FindBar.Option.REGEX))
        .settle();
    search(app, "(alpha");
    assertThat(state(app).phase()).isInstanceOf(ProjectSearch.Failed.class);
    search(app, "");
    assertThat(state(app).results()).isEmpty();
    assertThat(state(app).phase()).isInstanceOf(ProjectSearch.Idle.class);
  }

  @Example
  void replaceAllChangesOpenFilesInMemoryAndTheOthersOnDisk() throws IOException {
    var app = pad();
    app.doubleClick("a.txt").settle();
    app.send(new ProjectSearch.Show()).settle();
    search(app, "alpha");
    app.send(new ProjectSearch.Replace("omega")).send(new ProjectSearch.ReplaceAll()).settle();
    var open =
        app.state().texts().stream()
            .filter(d -> d.path().filter(p -> p.endsWith("a.txt")).isPresent())
            .findFirst()
            .orElseThrow();
    assertThat(open.text().toString()).isEqualTo("omega\nbeta omega\n");
    assertThat(Files.readString(root.resolve("a.txt")))
        .isEqualTo("alpha\nbeta alpha\n"); // edited, not saved
    assertThat(Files.readString(root.resolve("src/b.txt")))
        .isEqualTo("gamma\r\nomega\r\n"); // line ends kept
    assertThat(state(app).results()).isEmpty(); // out of date until the query runs again
    search(app, "omega");
    assertThat(state(app).count()).isEqualTo(3);
  }

  @Example
  void theFiltersNarrowTheFilesRead() {
    var app = pad();
    app.send(new ProjectSearch.Show()).settle();
    app.send(new ProjectSearch.Include("src/**")).settle();
    search(app, "alpha");
    assertThat(state(app).results())
        .extracting(f -> root.relativize(f.file()).toString().replace('\\', '/'))
        .containsExactly("src/b.txt");
    assertThat(app.dump()).contains("input \"src/**\"");

    app.send(new ProjectSearch.Include("")).send(new ProjectSearch.Exclude("src")).settle();
    search(app, "alpha");
    assertThat(state(app).results())
        .extracting(f -> root.relativize(f.file()).toString().replace('\\', '/'))
        .containsExactly("a.txt");

    app.send(new ProjectSearch.Exclude("*.txt")).settle();
    search(app, "alpha");
    assertThat(state(app).results()).isEmpty();
    assertThat(state(app).phase()).isInstanceOf(ProjectSearch.Done.class);

    app.send(new ProjectSearch.Exclude("[z-a]")).settle();
    search(app, "alpha");
    assertThat(state(app).phase())
        .isEqualTo(new ProjectSearch.Failed("Files to exclude: Not a glob: [z-a]"));
  }

  @Example
  void typingAFilterRunsTheQueryAgain() {
    var app = pad();
    app.send(new ProjectSearch.Show()).settle();
    search(app, "alpha");
    assertThat(state(app).count()).isEqualTo(3);
    app.send(new ProjectSearch.Include("a.txt")).settle();
    assertThat(state(app).count()).isEqualTo(2);
    assertThat(state(app).results()).hasSize(1);
  }

  @Example
  void aFileOverTheSizeSettingIsSkipped() throws IOException {
    var big = root.resolve("big.txt");
    Files.writeString(big, "alpha\n" + "x".repeat(1_100_000));
    assertThat(ProjectSearch.text(big, 1_000_000L)).isEmpty();
    assertThat(ProjectSearch.text(big, 2_000_000L)).isPresent();
    var app = pad();
    assertThat(ProjectSearch.maxBytes(app.state())).isEqualTo(8_000_000L);
    var one = app.state().prefs(app.state().prefs().option("search.max_file_size", "1"));
    assertThat(ProjectSearch.maxBytes(one)).isEqualTo(1_000_000L);
    app.send(new ProjectSearch.Show()).settle();
    search(app, "alpha");
    assertThat(state(app).results()).hasSize(3); // the big file is read at 8 MB
  }

  @Example
  void gitIgnoredFilesAreLeftOut() {
    var repo =
        Changes.Repo.of(
            root.toAbsolutePath().normalize(),
            new Git.Status(new Git.Head("abc", "main", "", 0, 0), List.of(new Git.Ignored("src/"))),
            List.of(),
            Optional.empty());
    var index = List.of(root.resolve("a.txt"), root.resolve("src/b.txt"));
    assertThat(ProjectSearch.files(index, Optional.of(repo)))
        .containsExactly(root.resolve("a.txt"));
    assertThat(ProjectSearch.files(index, Optional.empty())).isEqualTo(index);
  }
}
