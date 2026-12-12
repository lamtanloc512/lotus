package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.LocalDateTime;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * The laws of where a session in a worktree works ({@link WorktreeSession#beside}): the folder is a
 * sibling of the checkout that starts with its name; two different seconds give different folders
 * and branches; the branch is a name git takes.
 */
class WorktreeSessionLawsTest {

  @Provide
  Arbitrary<LocalDateTime> times() {
    return Arbitraries.longs()
        .between(0, 4_000_000_000L)
        .map(s -> LocalDateTime.of(2000, 1, 1, 0, 0).plusSeconds(s));
  }

  @Provide
  Arbitrary<Path> repos() {
    return Arbitraries.strings()
        .withChars("abcxyz-_. 0123")
        .ofMinLength(1)
        .ofMaxLength(10)
        .filter(n -> !n.isBlank() && !n.equals(".") && !n.equals(".."))
        .map(n -> Path.of("/work", n));
  }

  /** Law: the worktree is beside the checkout, named after it. */
  @Property
  void theWorktreeIsBesideTheCheckoutNamedAfterIt(
      @ForAll("repos") Path repo, @ForAll("times") LocalDateTime at) {
    var w = WorktreeSession.beside(repo, at);
    assertThat(w.folder().getParent()).isEqualTo(repo.getParent());
    assertThat(w.folder().getFileName().toString())
        .startsWith(repo.getFileName() + "-")
        .isNotEqualTo(repo.getFileName().toString());
  }

  /** Law: two different seconds give different folders and different branches. */
  @Property
  void differentSecondsGiveDifferentPlaces(
      @ForAll("repos") Path repo,
      @ForAll("times") LocalDateTime a,
      @ForAll("times") LocalDateTime b) {
    var x = WorktreeSession.beside(repo, a.withNano(0));
    var y = WorktreeSession.beside(repo, b.withNano(0));
    assertThat(x.equals(y)).isEqualTo(a.withNano(0).equals(b.withNano(0)));
    if (!a.withNano(0).equals(b.withNano(0))) {
      assertThat(x.folder()).isNotEqualTo(y.folder());
      assertThat(x.branch()).isNotEqualTo(y.branch());
    }
  }

  /** Law: the branch is a name git takes. */
  @Property
  void theBranchIsANameGitTakes(@ForAll("repos") Path repo, @ForAll("times") LocalDateTime at) {
    var b = WorktreeSession.beside(repo, at).branch();
    assertThat(b).doesNotContain(" ", "..", "~", "^", ":", "?", "*", "[", "\\", "@{", "//");
    assertThat(b)
        .doesNotEndWith(".")
        .doesNotEndWith("/")
        .doesNotStartWith("/")
        .doesNotStartWith("-");
  }
}
