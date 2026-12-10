package lotus.studio.domain.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import lotus.api.Position;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Laws of git's timings: the fetch that runs by itself ({@link GitRules#fetchKey}, {@link
 * GitRules#fetching}) and the blame's delay ({@link BlameRules#pausing}, {@link
 * BlameRules#rested}).
 */
class GitTimingLawsTest {

  private static final Path FILE = Path.of("/r/a.txt");

  private static Repo repo(String top, boolean remote) {
    var status = new Git.Status(new Git.Head("0".repeat(40), "main", "", 0, 0), List.of());
    return Repo.of(
        Path.of(top),
        status,
        List.of(),
        remote ? Optional.of(new Git.Remote("origin", "git@x:y.git")) : Optional.empty());
  }

  @Provide
  Arbitrary<String> keys() {
    return Arbitraries.of("", "/a|60", "/a|15", "/b|60");
  }

  /** Law: off, or without a remote, gives no key; two repositories or intervals give two keys. */
  @Property
  void aKeyNeedsTheSettingAndARemote(
      @ForAll boolean on, @ForAll boolean remote, @ForAll @IntRange(min = 15, max = 90) int every) {
    var key = GitRules.fetchKey(Optional.of(repo("/a", remote)), on, every);
    assertThat(key.isEmpty()).isEqualTo(!on || !remote);
    assertThat(GitRules.fetchKey(Optional.empty(), on, every)).isEmpty();
    if (on && remote) {
      assertThat(GitRules.fetchKey(Optional.of(repo("/b", true)), true, every)).isNotEqualTo(key);
      assertThat(GitRules.fetchKey(Optional.of(repo("/a", true)), true, every + 1))
          .isNotEqualTo(key);
    }
  }

  /**
   * Laws: following the same key twice is following it once; a new timer's chain is above every
   * earlier one's; no key means no timer.
   */
  @Property
  void followingKeysCountsTimersOn(@ForAll("keyLists") List<String> keys) {
    var timer = AutoFetch.NONE;
    int highest = 0;
    for (var key : keys) {
      var next = GitRules.fetching(timer, key);
      assertThat(GitRules.fetching(next, key)).isEqualTo(next);
      assertThat(next.running()).isEqualTo(!key.isEmpty());
      if (next.running() && !key.equals(timer.key())) {
        assertThat(next.chain()).isGreaterThan(highest);
      }
      highest = Math.max(highest, next.chain());
      timer = next;
    }
  }

  @Provide
  Arbitrary<List<String>> keyLists() {
    return keys().list().ofMaxSize(12);
  }

  /**
   * Laws: with no delay the caret has always rested; with one, it rests only after the rest on its
   * very line, and a move to another line starts the wait again.
   */
  @Property
  void theBlameWaitsOnTheCaretsLine(
      @ForAll @IntRange(min = 0, max = 3) int line,
      @ForAll @IntRange(min = 0, max = 3) int other,
      @ForAll @IntRange(min = 0, max = 2000) int delay) {
    var d = doc(line);
    var s = GitState.NONE;
    if (delay == 0) {
      assertThat(BlameRules.rested(s, d, 0)).isTrue();
      assertThat(BlameRules.pausing(s, d, 0)).isEmpty();
      return;
    }
    var paused = BlameRules.pausing(s, d, delay).orElseThrow();
    assertThat(BlameRules.rested(paused, d, delay)).isFalse();
    assertThat(BlameRules.pausing(paused, d, delay)).isEmpty();
    var rested = BlameRules.rest(paused, FILE, line);
    assertThat(BlameRules.rested(rested, d, delay)).isTrue();
    var moved = doc(other);
    if (other != line) {
      assertThat(BlameRules.rested(rested, moved, delay)).isFalse();
      var again = BlameRules.pausing(rested, moved, delay).orElseThrow();
      assertThat(BlameRules.rest(again, FILE, line)).isEqualTo(again);
    }
  }

  private static Tab.Doc doc(int line) {
    var text = "a\nb\nc\nd\n";
    var d = Tab.Doc.read(FILE, Rope.of(text), "\n", "UTF-8");
    return d.caret(new Position(line + 1, 1, line * 2, 0));
  }
}
