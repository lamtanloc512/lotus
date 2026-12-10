package lotus.studio.application.quickopen;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.studio.application.Requests;
import lotus.studio.application.editor.EditorHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.FolderRules;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.quickopen.Fuzzy;
import lotus.studio.domain.quickopen.QuickOpen;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.quickopen.QuickOpenRules;
import lotus.studio.domain.settings.Settings;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Go to File's handler and reactions: the field opens and walks the folder, typing narrows and
 * ranks, Enter opens the chosen file in the editor, the index follows the folder and drops answers
 * for another, and the files shown lately come first when nothing is typed.
 */
class QuickOpenHandlerTest {

  private static final Path ROOT = Path.of("/p");

  private static final List<Path> FILES =
      List.of(
          ROOT.resolve("pom.xml"),
          ROOT.resolve("src/main/java/lotus/QuickOpen.java"),
          ROOT.resolve("src/main/java/lotus/Studio.java"),
          ROOT.resolve("src/test/java/lotus/StudioTest.java"),
          ROOT.resolve("docs/readme.md"));

  private final QuickOpenHandler handler = new QuickOpenHandler();

  private Next<Studio, Message> send(Studio s, QuickOpenMessage msg) {
    return handler.update(s, msg);
  }

  private Studio after(Studio s, QuickOpenMessage... msgs) {
    for (var m : msgs) {
      s = send(s, m).state();
    }
    return s;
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

  private static List<Object> asked(Next<Studio, Message> next) {
    return next.cmd().leaves().stream()
        .<Object>mapMulti((leaf, out) -> {
          if (leaf instanceof Cmd.Perform<?, Message> p && p.work() instanceof Requests.Ask<?> a) {
            out.accept(a.request());
          }
        })
        .toList();
  }

  private static Studio opened() {
    var s = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    return s.folder(FolderRules.opened(ROOT));
  }

  private Studio indexed(List<Path> files) {
    return after(opened(), new QuickOpenMessage.Indexed(ROOT, FileIndex.LIMIT, Result.ok(files)));
  }

  @Example
  void showOpensTheFieldAndWalksTheFolder() {
    var shown = send(opened(), new QuickOpenMessage.Show());
    assertThat(shown.state().quickOpen().finder()).isPresent();
    assertThat(asked(shown)).containsExactly(new IndexFolder(ROOT, FileIndex.LIMIT));
    assertThat(send(shown.state(), new QuickOpenMessage.Show()).state()).isSameAs(shown.state());
  }

  @Example
  void typingFiltersAndEnterOpensTheChosenFileInTheEditor() {
    var s =
        after(indexed(FILES), new QuickOpenMessage.Show(), new QuickOpenMessage.Typed("studiot"));
    assertThat(QuickOpenRules.hits(s))
        .containsExactly(ROOT.resolve("src/test/java/lotus/StudioTest.java"));
    var ran = send(s, new QuickOpenMessage.Confirm());
    assertThat(ran.state().quickOpen().finder()).isEmpty();
    assertThat(sent(ran))
        .containsExactly(
            new EditorMessage.Open(ROOT.resolve("src/test/java/lotus/StudioTest.java")));
  }

  @Example
  void theIndexArrivingWhileOpenMatchesTheTextAgain() {
    var s = after(opened(), new QuickOpenMessage.Show(), new QuickOpenMessage.Typed("quick"));
    assertThat(QuickOpenRules.hits(s)).isEmpty();
    s = after(s, new QuickOpenMessage.Indexed(ROOT, FileIndex.LIMIT, Result.ok(FILES)));
    assertThat(QuickOpenRules.hits(s))
        .containsExactly(ROOT.resolve("src/main/java/lotus/QuickOpen.java"));
  }

  @Example
  void anAnswerForAnotherFolderIsDropped() {
    var s =
        after(
            opened(),
            new QuickOpenMessage.Indexed(
                Path.of("/other"), 10, Result.ok(List.of(Path.of("/other/a")))));
    assertThat(s.quickOpen().index()).isEmpty();
  }

  @Example
  void escapeClosesAndOpensNothing() {
    var start = indexed(FILES);
    var s = after(start, new QuickOpenMessage.Show(), new QuickOpenMessage.Typed("pom"));
    var closed = send(s, new QuickOpenMessage.Close());
    assertThat(closed.state()).isEqualTo(start);
    assertThat(sent(closed)).isEmpty();
    assertThat(sent(send(start, new QuickOpenMessage.Pick(FILES.getFirst())))).isEmpty();
  }

  @Example
  void theIndexFollowsTheFolder() {
    var reaction = new IndexFollowsFolder();
    var none = Studio.initial(Settings.DEFAULT, false, Platform.MAC);
    var open = Next.<Studio, Message>of(opened());
    assertThat(sent(reaction.react(none, new FilesMessage.Open(ROOT), open)))
        .containsExactly(new QuickOpenMessage.Refresh());
    var changed = new FilesMessage.Changed(Set.of(ROOT));
    assertThat(sent(reaction.react(opened(), changed, open)))
        .containsExactly(new QuickOpenMessage.Refresh());
    var same = Next.<Studio, Message>of(opened());
    assertThat(reaction.react(opened(), new QuickOpenMessage.Show(), same)).isSameAs(same);
    var nothing = Next.<Studio, Message>of(none);
    assertThat(reaction.react(none, changed, nothing)).isSameAs(nothing);
  }

  @Example
  void filesShownLatelyComeFirstTheShownOneLast() {
    var editor = new EditorHandler();
    var recent = new RecentFiles();
    var s = indexed(FILES);
    for (var file : List.of(FILES.get(2), FILES.get(4))) {
      var before = s;
      var o = editor.update(s, new EditorMessage.Open(file));
      o = recent.react(before, new EditorMessage.Open(file), o);
      var read =
          new EditorMessage.Read(file, Result.ok(new Contents.Text(Rope.of("x"), "\n", "UTF-8")));
      var mid = o.state();
      s = recent.react(mid, read, editor.update(mid, read)).state();
    }
    assertThat(s.quickOpen().recent()).containsExactly(FILES.get(4), FILES.get(2));
    s = after(s, new QuickOpenMessage.Show());
    var hits = QuickOpenRules.hits(s);
    assertThat(hits.subList(0, 2)).containsExactly(FILES.get(2), FILES.get(4));
    assertThat(hits).hasSize(FILES.size()).doesNotHaveDuplicates();
  }

  @Provide
  Arbitrary<List<QuickOpenMessage>> browsing() {
    Arbitrary<QuickOpenMessage> one =
        Arbitraries.oneOf(
            Arbitraries.integers().between(-4, 4).map(QuickOpenMessage.Move::new),
            Arbitraries.of("", "s", "st", "stu", "java", "zz", "S", "src/", "o")
                .map(QuickOpenMessage.Typed::new));
    return one.list().ofMaxSize(8);
  }

  /**
   * Law: while open, the chosen row is one of the rows, and the rows for the text typed are what
   * matching the whole index from scratch ranks.
   */
  @Property
  void typingNarrowsAsMatchingAgainWouldAndTheChoiceStaysInTheList(
      @ForAll("browsing") List<QuickOpenMessage> msgs) {
    var s = after(indexed(FILES), new QuickOpenMessage.Show());
    var index = s.quickOpen().index().orElseThrow();
    for (var m : msgs) {
      s = send(s, m).state();
      var f = s.quickOpen().finder().orElseThrow();
      var rows = QuickOpenRules.hits(s);
      assertThat(rows.isEmpty() ? 0 : f.selected()).isBetween(0, Math.max(0, rows.size() - 1));
      var q = Fuzzy.query(f.typed());
      if (!q.isEmpty()) {
        assertThat(rows).isEqualTo(Fuzzy.ranked(Fuzzy.filter(index.files(), q), q, QuickOpen.MAX));
      }
    }
  }

  /** Law: opening, browsing and closing changes nothing. */
  @Property
  void browsingThenClosingChangesNothing(@ForAll("browsing") List<QuickOpenMessage> msgs) {
    var start = indexed(FILES);
    var s = after(start, new QuickOpenMessage.Show());
    for (var m : msgs) {
      s = send(s, m).state();
    }
    assertThat(after(s, new QuickOpenMessage.Close())).isEqualTo(start);
  }

  @Example
  void theListHoldsAtMostMax() {
    var many =
        IntStream.range(0, QuickOpen.MAX * 3)
            .mapToObj(i -> ROOT.resolve("f" + i + ".txt"))
            .toList();
    var s = after(indexed(many), new QuickOpenMessage.Show());
    assertThat(QuickOpenRules.hits(s)).hasSize(QuickOpen.MAX);
    assertThat(s.quickOpen().index().orElseThrow().files()).hasSize(QuickOpen.MAX * 3);
  }
}
