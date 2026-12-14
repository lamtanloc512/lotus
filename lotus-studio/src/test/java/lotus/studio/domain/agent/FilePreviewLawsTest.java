package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

/** The laws of {@link FilePreview} and {@link FilePreviews}. */
class FilePreviewLawsTest {

  @Provide
  Arbitrary<List<String>> paths() {
    return Arbitraries.of("a.txt", "src/b.java", "src/c.go", "d.md", "e/f.rs", "g.py")
        .list()
        .ofMinSize(1)
        .ofMaxSize(20);
  }

  private static FilePreview opened(List<String> paths) {
    var p = FilePreview.EMPTY;
    for (var path : paths) {
      p = p.open(path, FilePreview.Mode.FILE);
    }
    return p;
  }

  /** Law: opening an open file again keeps one tab of it, in its place, and shows it. */
  @Property
  void openingTwiceKeepsOneTabAndShowsIt(
      @ForAll("paths") List<String> paths, @ForAll @IntRange(max = 19) int pick) {
    var p = opened(paths);
    var path = paths.get(pick % paths.size());
    var again = p.open(path, FilePreview.Mode.DIFF);
    assertThat(again.tabs().stream().filter(t -> t.path().equals(path)).count()).isEqualTo(1);
    assertThat(again.shown()).contains(path);
    assertThat(again.tabs().stream().map(FilePreview.Tab::path).toList())
        .isEqualTo(p.tabs().stream().map(FilePreview.Tab::path).toList());
  }

  /** Law: the strip never holds more than its most, nor a file twice, and keeps the one opened. */
  @Property
  void theStripIsBoundedAndKeepsTheOneOpened(
      @ForAll @Size(min = 1, max = 30) List<@IntRange(max = 40) Integer> names) {
    var p = FilePreview.EMPTY;
    for (var n : names) {
      var path = "f" + n + ".txt";
      p = p.open(path, FilePreview.Mode.FILE);
      assertThat(p.tabs()).hasSizeLessThanOrEqualTo(FilePreview.MAX);
      assertThat(p.find(path)).isPresent();
      assertThat(p.shown()).contains(path);
    }
    assertThat(p.tabs().stream().map(FilePreview.Tab::path).distinct().count())
        .isEqualTo(p.tabs().size());
  }

  /** Law: closing the shown tab shows a neighbour: the one before it, or after it for the first. */
  @Property
  void closingTheShownTabShowsANeighbour(
      @ForAll("paths") List<String> paths, @ForAll @IntRange(max = 19) int pick) {
    var p = opened(paths);
    var path = p.tabs().get(pick % p.tabs().size()).path();
    var shown = p.show(path);
    int at = shown.tabs().indexOf(shown.find(path).orElseThrow());
    var closed = shown.closeShown();
    assertThat(closed.find(path)).isEmpty();
    if (closed.tabs().isEmpty()) {
      assertThat(closed.shown()).isEmpty();
    } else {
      assertThat(closed.shown()).contains(closed.tabs().get(Math.max(0, at - 1)).path());
    }
  }

  /** Law: closing the last tab leaves no file shown, so the panel shows its Overview again. */
  @Property
  void closingTheLastClosesThePreview(@ForAll("paths") List<String> paths) {
    var p = opened(paths);
    while (!p.tabs().isEmpty()) {
      p = p.closeShown().close(p.tabs().getFirst().path());
    }
    assertThat(p.viewing()).isFalse();
    assertThat(p.current()).isEmpty();
  }

  /** Law: closing a tab that is not shown keeps the shown one shown. */
  @Property
  void closingAnotherTabKeepsTheShownOne(
      @ForAll("paths") List<String> paths, @ForAll @IntRange(max = 19) int pick) {
    var p = opened(paths);
    var other = p.tabs().get(pick % p.tabs().size()).path();
    if (p.shown().equals(Optional.of(other))) {
      return;
    }
    assertThat(p.close(other).shown()).isEqualTo(p.shown());
  }

  /** Law: showing the Overview keeps every tab, and showing a tab again changes no order. */
  @Property
  void theOverviewKeepsTheTabs(@ForAll("paths") List<String> paths) {
    var p = opened(paths);
    var o = p.overview();
    assertThat(o.viewing()).isFalse();
    assertThat(o.tabs()).isEqualTo(p.tabs());
    var back = o.show(p.tabs().getFirst().path());
    assertThat(back.tabs().stream().map(FilePreview.Tab::path).toList())
        .isEqualTo(p.tabs().stream().map(FilePreview.Tab::path).toList());
  }

  /** Law: what one session has open is its own: changing it leaves every other session's. */
  @Property
  void sessionsAreKeptApart(
      @ForAll("paths") List<String> mine, @ForAll("paths") List<String> theirs) {
    var both = FilePreviews.EMPTY.with("s1", opened(mine)).with("s2", opened(theirs));
    var changed = both.with("s1", both.of("s1").closeShown().open("z.txt", FilePreview.Mode.FILE));
    assertThat(changed.of("s2")).isEqualTo(both.of("s2"));
    assertThat(changed.forgotten("s1").of("s2")).isEqualTo(both.of("s2"));
    assertThat(changed.forgotten("s1").of("s1")).isEqualTo(FilePreview.EMPTY);
    assertThat(FilePreviews.EMPTY.of("s3")).isEqualTo(FilePreview.EMPTY);
  }

  /**
   * Law: a file inside the folder is keyed relative to it, and the same file once however named.
   */
  @Property
  void aFileIsKeyedOnceHoweverItIsNamed(@ForAll("paths") List<String> paths) {
    var root = Optional.of(Path.of("/work/shop"));
    for (var p : paths) {
      assertThat(FilePreview.key(root, "/work/shop/" + p)).isEqualTo(p);
      assertThat(FilePreview.key(root, "./" + p)).isEqualTo(p);
    }
    assertThat(FilePreview.key(root, "/elsewhere/x.txt")).isEqualTo("/elsewhere/x.txt");
  }
}
