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
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The project search's pure part: hits with their lines and previews, and the page's states. */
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
}
