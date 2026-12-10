package lotus.studio.domain.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.studio.domain.editor.Tab;
import org.junit.jupiter.api.Test;

/** Examples of git's rules: the sync button, tints, the blame line and a new file's marks. */
class GitRulesTest {

  private static Git.Head head(String upstream, int ahead, int behind) {
    return new Git.Head("a".repeat(40), "main", upstream, ahead, behind);
  }

  @Test
  void theSyncButtonPullsPushesOrPublishes() {
    var origin = Optional.of(new Git.Remote("origin", "git@example.com:a/b.git"));
    assertThat(GitRules.sync(head("", 0, 0), origin)).contains(GitPage.Sync.PUBLISH);
    assertThat(GitRules.sync(head("", 0, 0), Optional.empty())).isEmpty();
    assertThat(GitRules.sync(head("origin/main", 2, 1), origin)).contains(GitPage.Sync.PULL);
    assertThat(GitRules.sync(head("origin/main", 2, 0), origin)).contains(GitPage.Sync.PUSH);
    assertThat(GitRules.sync(head("origin/main", 0, 0), origin)).contains(GitPage.Sync.FETCH);
    assertThat(GitRules.remoteOf(head("up/main", 0, 0), origin)).contains("up");
    assertThat(GitRules.remoteOf(head("", 0, 0), origin)).contains("origin");
  }

  @Test
  void aRepoTintsFilesAndTheFoldersAboveThem() {
    var top = Path.of("/r");
    var status =
        new Git.Status(
            head("", 0, 0),
            List.of(
                new Git.Changed("src/a.txt", Git.Change.UNMODIFIED, Git.Change.MODIFIED),
                new Git.Untracked("new/"),
                new Git.Ignored("target/")));
    var repo = Repo.of(top, status, List.of(), Optional.empty());
    assertThat(repo.tint(top.resolve("src/a.txt"), false)).contains(Git.Tint.MODIFIED);
    assertThat(repo.tint(top.resolve("src"), true)).contains(Git.Tint.MODIFIED);
    assertThat(repo.tint(top.resolve("new/b.txt"), false)).contains(Git.Tint.UNTRACKED);
    assertThat(repo.tint(top.resolve("target/x.class"), false)).contains(Git.Tint.IGNORED);
    assertThat(repo.tint(top.resolve("README.md"), false)).isEmpty();
    assertThat(repo.tint(Path.of("/elsewhere/a"), false)).isEmpty();
    assertThat(repo.changes()).isEqualTo(2);
  }

  @Test
  void theBlameLineSaysWhoWhenAndWhat() {
    var now = Instant.parse("2026-12-10T12:00:00Z");
    var c =
        new Git.Commit(
            "b".repeat(40), "Ada", "ada@example.com", now.minus(Duration.ofDays(3)), "Fix it");
    assertThat(BlameRules.label(c, now)).isEqualTo("Ada, 3 days ago · Fix it");
    var mine = new Git.Commit("0".repeat(40), "Not Committed Yet", "", now, "");
    assertThat(BlameRules.label(mine, now)).isEqualTo("You, not committed yet");
    assertThat(BlameRules.ago(now, now)).isEqualTo("just now");
    var longOne = new Git.Commit("c".repeat(40), "A", "", now, "x".repeat(100));
    assertThat(BlameRules.label(longOne, now)).hasSizeLessThan(80).endsWith("…");
  }

  @Test
  void aNewFileIsMarkedAddedOnlyOnceTheStatusSaysSo() {
    var top = Path.of("/r");
    var file = top.resolve("n.txt");
    var doc = Tab.Doc.read(file, Rope.of("a\nb\n"), "\n", "UTF-8");
    var state = GitState.NONE.files(Map.of(file, new Base.New()));
    assertThat(GitRules.marks(state, doc)).isEmpty();
    var status = new Git.Status(head("", 0, 0), List.of(new Git.Untracked("n.txt")));
    var known = state.repo(Optional.of(Repo.of(top, status, List.of(), Optional.empty())));
    assertThat(GitRules.marks(known, doc)).hasSize(1);
    assertThat(GitRules.marks(known, doc).getFirst().to()).isEqualTo(2);
  }
}
