package lotus.studio.application.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Position;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.git.Git;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.quickopen.QuickOpenRules;
import lotus.studio.domain.search.FileHits;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.Hit;
import lotus.studio.domain.search.Phase;
import lotus.studio.domain.search.ProjectSearch;
import lotus.studio.domain.search.ProjectSearchMessage;
import lotus.studio.domain.search.ProjectSearchRules;
import lotus.studio.domain.search.Search;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.StringLength;

/**
 * The Search page's handler: typing rests before the query runs and stops the older search, Enter
 * and a switch run it at once, matches for older queries are dropped, a result opens its file with
 * the match selected, and Replace All changes open tabs in memory and asks for the rest.
 */
class ProjectSearchHandlerTest {

  private static final Path ROOT = Path.of("/p");
  private static final Path A = ROOT.resolve("a.txt");
  private static final Path B = ROOT.resolve("b.txt");

  private final ProjectSearchHandler handler = new ProjectSearchHandler();

  private Next<Studio, Message> send(Studio s, ProjectSearchMessage msg) {
    return handler.update(s, msg);
  }

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static List<Message> sent(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Message>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Send s) {
            out.accept(s.message());
          }
        })
        .toList();
  }

  private static Studio opened() {
    return Studio.initial(Settings.DEFAULT, false, Platform.MAC).folder(FolderRules.opened(ROOT));
  }

  private static Hit hit(int start) {
    return new Hit(new TextRange(start, start + 2), 1, "ab", 0, 2);
  }

  @Property
  void typingRestsThenRunsOnlyTheLastQuery(@ForAll @StringLength(min = 1, max = 8) String text) {
    var typed = send(opened(), new ProjectSearchMessage.Query(text));
    int gen = typed.state().find().project().generation();
    assertThat(asked(typed)).containsExactly(new Rest(gen, ProjectSearch.REST_MS));
    var newer = send(typed.state(), new ProjectSearchMessage.Query(text + "x"));
    var stale = send(newer.state(), new ProjectSearchMessage.Due(gen, Result.ok(gen)));
    assertThat(stale.state()).isEqualTo(newer.state());
    assertThat(asked(stale)).isEmpty();
    int last = newer.state().find().project().generation();
    var due = send(newer.state(), new ProjectSearchMessage.Due(last, Result.ok(last)));
    assertThat(due.state().find().project().phase()).isInstanceOf(Phase.Searching.class);
    assertThat(asked(due)).singleElement().isInstanceOf(SearchFiles.class);
    var request = (SearchFiles) asked(due).getFirst();
    assertThat(request.generation()).isEqualTo(last);
    assertThat(request.find().text()).isEqualTo(text + "x");
  }

  @Example
  void anEmptyQueryAsksNoSearchButStopsTheOldOne() {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    var cleared = send(s, new ProjectSearchMessage.Query(""));
    int gen = cleared.state().find().project().generation();
    assertThat(asked(cleared)).containsExactly(new Rest(gen, 0));
    var due = send(cleared.state(), new ProjectSearchMessage.Due(gen, Result.ok(gen)));
    assertThat(asked(due)).isEmpty();
  }

  @Example
  void enterAndASwitchRunAtOnceWithTheIndexAndTheOpenTabs() {
    var e =
        EditorRules.opened(opened().editors(), A, new Contents.Text(Rope.of("ab"), "\n", "UTF-8"));
    var s = send(opened().editors(e), new ProjectSearchMessage.Query("ab")).state();
    var run = send(s, new ProjectSearchMessage.Run());
    var request = (SearchFiles) asked(run).getFirst();
    assertThat(request.root()).isEqualTo(ROOT);
    assertThat(request.files()).isEmpty();
    assertThat(request.open()).containsOnlyKeys(A);
    var flipped = send(run.state(), new ProjectSearchMessage.Toggle(Search.Option.MATCH_CASE));
    var again = (SearchFiles) asked(flipped).getFirst();
    assertThat(again.find().options().matchCase()).isTrue();
    assertThat(again.generation()).isGreaterThan(request.generation());
  }

  @Example
  void aBadPatternFailsWithoutReading() {
    var s = send(opened(), new ProjectSearchMessage.Toggle(Search.Option.REGEX)).state();
    s = send(s, new ProjectSearchMessage.Query("(")).state();
    var run = send(s, new ProjectSearchMessage.Run());
    assertThat(run.state().find().project().phase()).isInstanceOf(Phase.Failed.class);
    assertThat(asked(run)).isEmpty();
  }

  @Example
  void withNoFolderItSaysSo() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    s = send(s, new ProjectSearchMessage.Query("ab")).state();
    var run = send(s, new ProjectSearchMessage.Run());
    assertThat(run.state().find().project().phase()).isInstanceOf(Phase.Failed.class);
  }

  @Example
  void openingAResultOpensItsFileAndSelectsTheMatch() {
    var h = hit(4);
    var next = send(opened(), new ProjectSearchMessage.Open(A, h));
    assertThat(sent(next))
        .containsExactly(new EditorMessage.Open(A), new FindMessage.Reveal(A, h.range()));
  }

  @Example
  void replaceAllChangesOpenTabsAndAsksForTheOthers() {
    var e =
        EditorRules.opened(
            opened().editors(), A, new Contents.Text(Rope.of("ab ab"), "\n", "UTF-8"));
    var s = opened().editors(e);
    s = send(s, new ProjectSearchMessage.Query("ab")).state();
    s = send(s, new ProjectSearchMessage.ReplaceTyped("X")).state();
    s = send(s, new ProjectSearchMessage.Run()).state();
    int gen = s.find().project().generation();
    s =
        send(
                s,
                new ProjectSearchMessage.Found(
                    gen,
                    List.of(
                        new FileHits(A, List.of(hit(0), hit(3))),
                        new FileHits(B, List.of(hit(0))))))
            .state();
    s = send(s, new ProjectSearchMessage.Ended(gen, Result.ok(new Phase.Done(2, false)))).state();
    assertThat(ProjectSearchRules.summary(s.find().project())).isEqualTo("3 results in 2 files");
    var replaced = send(s, new ProjectSearchMessage.ReplaceAll());
    assertThat(replaced.state().editors().tab(A).orElseThrow().dirty()).isTrue();
    assertThat(asked(replaced))
        .containsExactly(
            new ReplaceInFiles(
                List.of(B), new Search.Find("ab", Search.Options.DEFAULT), "X", 8_000_000L));
    assertThat(replaced.state().find().project().results()).isEmpty();
    var told =
        send(
            replaced.state(),
            new ProjectSearchMessage.Replaced(
                1, 2, Result.ok(new ProjectSearchMessage.ReplaceSummary(1, 1, List.of()))));
    assertThat(told.state().notice()).isEqualTo("Replaced 3 matches in 2 files");
  }

  @Example
  void replaceAllWaitsForTheSearchToEnd() {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    s = send(s, new ProjectSearchMessage.Run()).state();
    int gen = s.find().project().generation();
    s =
        send(s, new ProjectSearchMessage.Found(gen, List.of(new FileHits(B, List.of(hit(0))))))
            .state();
    var replaced = send(s, new ProjectSearchMessage.ReplaceAll());
    assertThat(replaced.state()).isEqualTo(s);
    assertThat(asked(replaced)).isEmpty();
  }

  @Example
  void showSeedsTheQueryFromASelectionAndRunsIt() {
    var e =
        EditorRules.opened(
            opened().editors(), A, new Contents.Text(Rope.of("hello world"), "\n", "UTF-8"));
    e = EditorRules.caret(e, A, new Position(1, 12, 11, 5));
    var shown = send(opened().editors(e), new ProjectSearchMessage.Show());
    assertThat(shown.state().find().project().shown()).isTrue();
    assertThat(shown.state().find().project().query()).isEqualTo("world");
    assertThat(asked(shown)).singleElement().isInstanceOf(SearchFiles.class);
    assertThat(
            send(shown.state(), new ProjectSearchMessage.Hide()).state().find().project().shown())
        .isFalse();
  }

  @Example
  void ignoredFilesAreReadOnlyWithTheSetting() {
    var repo =
        Repo.of(
            ROOT,
            new Git.Status(
                new Git.Head("a".repeat(40), "main", "", 0, 0), List.of(new Git.Ignored("b.txt"))),
            List.of(),
            Optional.empty());
    var base = opened();
    var indexed = QuickOpenRules.indexed(base, ROOT, List.of(A, B), FileIndex.LIMIT);
    var s = indexed.git(indexed.git().repo(Optional.of(repo)));
    var typed = send(s, new ProjectSearchMessage.Query("ab")).state();
    var request = (SearchFiles) asked(send(typed, new ProjectSearchMessage.Run())).getFirst();
    assertThat(request.files().orElseThrow()).containsExactly(A);
    var all = typed.settings(typed.settings().option("search.include_ignored", "true"));
    var wide = (SearchFiles) asked(send(all, new ProjectSearchMessage.Run())).getFirst();
    assertThat(wide.files().orElseThrow()).containsExactlyInAnyOrder(A, B);
  }

  /** Law: typing a filter runs the query again as typing the query does, after the same rest. */
  @Property
  void typingAFilterRestsThenRunsTheQueryAgain(
      @ForAll @StringLength(min = 1, max = 8) String text, @ForAll boolean include) {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    int before = s.find().project().generation();
    var typed =
        send(
            s,
            include
                ? new ProjectSearchMessage.Include(text)
                : new ProjectSearchMessage.Exclude(text));
    var p = typed.state().find().project();
    int gen = p.generation();
    assertThat(gen).isGreaterThan(before);
    assertThat(p.results()).isEmpty();
    assertThat(include ? p.include() : p.exclude()).isEqualTo(text);
    assertThat(include ? p.exclude() : p.include()).isEmpty();
    assertThat(asked(typed)).containsExactly(new Rest(gen, ProjectSearch.REST_MS));
    var due = send(typed.state(), new ProjectSearchMessage.Due(gen, Result.ok(gen)));
    var bad = ProjectSearchRules.globs(text) instanceof Result.Err<?>;
    if (bad) {
      assertThat(due.state().find().project().phase()).isInstanceOf(Phase.Failed.class);
      assertThat(asked(due)).isEmpty();
    } else {
      assertThat(asked(due)).singleElement().isInstanceOf(SearchFiles.class);
    }
  }

  @Example
  void theFiltersAndTheSizeLimitGoWithTheSearch() {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    s = send(s, new ProjectSearchMessage.Include("src/**, *.md")).state();
    s = send(s, new ProjectSearchMessage.Exclude("**/generated")).state();
    var request = (SearchFiles) asked(send(s, new ProjectSearchMessage.Run())).getFirst();
    assertThat(request.include().patterns()).hasSize(2);
    assertThat(request.exclude().patterns()).hasSize(1);
    assertThat(request.include().excludes("src/a/B.java")).isTrue();
    assertThat(request.exclude().excludes("src/generated/C.java")).isTrue();
    assertThat(request.most()).isEqualTo(8_000_000L);
    var small = s.settings(s.settings().option("search.max_file_size", "1"));
    var smaller = (SearchFiles) asked(send(small, new ProjectSearchMessage.Run())).getFirst();
    assertThat(smaller.most()).isEqualTo(1_000_000L);
  }

  @Example
  void aFilterThatIsNotAGlobFailsWithoutReading() {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    s = send(s, new ProjectSearchMessage.Exclude("[z-a]")).state();
    var run = send(s, new ProjectSearchMessage.Run());
    assertThat(run.state().find().project().phase())
        .isEqualTo(new Phase.Failed("Files to exclude: Not a glob: [z-a]"));
    assertThat(asked(run)).isEmpty();
  }

  @Example
  void withSearchOnTypeOffAFilterWaitsForEnter() {
    var s = send(opened(), new ProjectSearchMessage.Query("ab")).state();
    s = s.settings(s.settings().option("search.search_on_type", "false"));
    var typed = send(s, new ProjectSearchMessage.Include("src"));
    assertThat(typed.state().find().project().include()).isEqualTo("src");
    assertThat(asked(typed)).isEmpty();
    var run = send(typed.state(), new ProjectSearchMessage.Run());
    assertThat(asked(run)).singleElement().isInstanceOf(SearchFiles.class);
  }
}
