package lotus.studio.domain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * The laws of the sessions the Agent view's sidebar lists under a project ({@link ProjectSessions})
 * and of what the folder keeps ({@link SessionLibrary}): every open session once and every kept
 * file not open once, newest first, the latest {@code n} the first {@code n} of them; a project
 * shows at most what it has; the folder's sessions go under the project that holds it.
 */
class ProjectSessionsLawsTest {

  private static final long NOW = 1_764_759_071_000L;

  /** A kept file: its number, when it was written, and whether it can be read. */
  record Kept(int n, long ago, boolean readable) {}

  /** An open session: its number and when this run wrote it, or never ({@code -1}). */
  record Open(int n, long ago) {}

  /** What the folder holds: its open sessions and its kept files. */
  record Folder(List<Open> open, List<Kept> kept) {}

  @Provide
  Arbitrary<Folder> folders() {
    var ago = Arbitraries.longs().between(0, 400L * 86_400_000L);
    var kept =
        Combinators.combine(
                Arbitraries.integers().between(1, 30), ago, Arbitraries.of(true, true, false))
            .as(Kept::new)
            .list()
            .ofMaxSize(20)
            .uniqueElements(Kept::n);
    var open =
        Combinators.combine(
                Arbitraries.integers().between(1, 30),
                Arbitraries.oneOf(Arbitraries.just(-1L), ago))
            .as(Open::new)
            .list()
            .ofMinSize(1)
            .ofMaxSize(8)
            .uniqueElements(Open::n);
    return Combinators.combine(open, kept).as(Folder::new);
  }

  private static SessionFile file(Kept k) {
    var summary = new SessionCodec.Summary("s" + k.n(), "Kept " + k.n(), "/p", NOW - k.ago(), 2, 0);
    return new SessionFile(
        "s" + k.n(), k.readable() ? Result.ok(summary) : Result.err("line 1: not a session"));
  }

  /** The agent of {@code f}: its open sessions, then what its folder keeps listed. */
  private static Agent agent(Folder f) {
    var sessions = new ArrayList<Session>();
    for (var o : f.open()) {
      sessions.add(Session.start("s" + o.n(), Session.Mode.ASK));
    }
    var a =
        AgentRules.restored(
            Agent.starting("", Session.Mode.ASK), sessions, sessions.size() - 1, Map.of());
    var files = new ArrayList<SessionFile>();
    for (var k : f.kept()) {
      files.add(file(k));
    }
    var lib = SessionLibrary.EMPTY.now(NOW).listed(files);
    for (var o : f.open()) {
      if (o.ago() >= 0) {
        lib = lib.written("s" + o.n(), NOW - o.ago());
      }
    }
    return a.library(lib);
  }

  @Property
  void everyOpenSessionAndEveryKeptFileNotOpenIsListedOnce(@ForAll("folders") Folder f) {
    var a = agent(f);
    var page = ProjectSessions.latest(a, Integer.MAX_VALUE);
    var expected = new HashSet<String>();
    var open = new HashSet<String>();
    for (var o : f.open()) {
      expected.add("s" + o.n());
      open.add("s" + o.n());
    }
    for (var k : f.kept()) {
      if (k.readable()) {
        expected.add("s" + k.n());
      }
    }
    var ids = page.entries().stream().map(ProjectSessions.Entry::id).toList();
    assertThat(ids).doesNotHaveDuplicates();
    assertThat(new HashSet<>(ids)).isEqualTo(expected);
    assertThat(page.total()).isEqualTo(expected.size());
    for (var e : page.entries()) {
      assertThat(e.live()).isEqualTo(open.contains(e.id()));
    }
  }

  @Property
  void theNewestComeFirstAndOneNeverWrittenBeforeAll(@ForAll("folders") Folder f) {
    var entries = ProjectSessions.latest(agent(f), Integer.MAX_VALUE).entries();
    for (int i = 1; i < entries.size(); i++) {
      assertThat(entries.get(i - 1).at()).isGreaterThanOrEqualTo(entries.get(i).at());
    }
    for (var e : entries) {
      if (e.at() == Long.MAX_VALUE) {
        assertThat(e.live()).isTrue();
      }
    }
  }

  @Property
  void theLatestAreTheFirstOfAll(
      @ForAll("folders") Folder f, @ForAll @IntRange(min = 0, max = 50) int n) {
    var a = agent(f);
    var all = ProjectSessions.latest(a, Integer.MAX_VALUE);
    var latest = ProjectSessions.latest(a, n);
    assertThat(latest.total()).isEqualTo(all.total());
    assertThat(latest.entries())
        .isEqualTo(all.entries().subList(0, Math.min(n, all.entries().size())));
  }

  @Property
  void aProjectShowsAtMostWhatItHas(
      @ForAll @IntRange(min = 0, max = 200) int all, @ForAll boolean more) {
    int shown = ProjectSessions.shown(all, more);
    assertThat(shown).isLessThanOrEqualTo(all);
    assertThat(shown).isLessThanOrEqualTo(more ? ProjectSessions.MORE : ProjectSessions.SHOWN);
    assertThat(shown).isEqualTo(Math.min(all, more ? ProjectSessions.MORE : ProjectSessions.SHOWN));
  }

  @Provide
  Arbitrary<List<Path>> projects() {
    return Arbitraries.of(
            Path.of("/w"), Path.of("/w/app"), Path.of("/w/app/sub"), Path.of("/x"), Path.of("/w/b"))
        .list()
        .ofMaxSize(5)
        .uniqueElements();
  }

  @Provide
  Arbitrary<Path> roots() {
    return Arbitraries.of(
        Path.of("/w/app"), Path.of("/w/app/sub/deep"), Path.of("/x/y"), Path.of("/z"));
  }

  @Property
  void theFolderGoesUnderTheInnermostProjectThatHoldsIt(
      @ForAll("projects") List<Path> projects, @ForAll("roots") Path root) {
    var project = ProjectSessions.project(projects, Optional.empty(), root);
    assertThat(root.startsWith(project)).isTrue();
    assertThat(project.equals(root) || projects.contains(project)).isTrue();
    for (var p : projects) {
      if (root.startsWith(p)) {
        assertThat(project.getNameCount()).isGreaterThanOrEqualTo(p.getNameCount());
      }
    }
  }

  @Property
  void theOwnerGitNamesIsTheProject(
      @ForAll("projects") List<Path> projects, @ForAll("roots") Path root) {
    var owner = Path.of("/repo");
    assertThat(ProjectSessions.project(projects, Optional.of(owner), root)).isEqualTo(owner);
  }

  @Property
  void aListingKeepsTheReadableFilesNewestFirst(@ForAll("folders") Folder f) {
    var files = new ArrayList<SessionFile>();
    for (var k : f.kept()) {
      files.add(file(k));
    }
    var lib = SessionLibrary.EMPTY.listed(files);
    assertThat(lib.kept()).allMatch(x -> x.summary().isOk());
    assertThat(lib.kept()).hasSize((int) f.kept().stream().filter(Kept::readable).count());
    for (int i = 1; i < lib.kept().size(); i++) {
      assertThat(lib.kept().get(i - 1).saved()).isGreaterThanOrEqualTo(lib.kept().get(i).saved());
    }
  }

  @Property
  void aSaveMovesTheClockOnAndAForgottenFileGoes(
      @ForAll("folders") Folder f, @ForAll @IntRange(min = 1, max = 30) int n) {
    var a = agent(f);
    var id = "s" + n;
    var saved = a.library().written(id, NOW + 5_000);
    assertThat(saved.at(id)).contains(NOW + 5_000);
    assertThat(saved.now()).isEqualTo(NOW + 5_000);
    var gone = saved.forgotten(id);
    assertThat(gone.at(id)).isEmpty();
    assertThat(gone.kept()).noneMatch(x -> x.id().equals(id));
    assertThat(a.library().now(0)).isSameAs(a.library());
    assertThat(a.library().written(id, 0)).isSameAs(a.library());
  }

  @Property
  void aSessionMadeOrReopenedNeverTakesAKeptFilesId(
      @ForAll("folders") Folder f, @ForAll @IntRange(min = 1, max = 30) int n) {
    var a = agent(f);
    var made = a.start();
    for (var k : f.kept()) {
      if (k.readable()) {
        assertThat(made.session().id()).isNotEqualTo("s" + k.n());
      }
    }
    var id = "s" + n;
    var reopened = a.reopened(id);
    assertThat(reopened.session().id()).isEqualTo(id);
    assertThat(reopened.sessions().stream().filter(s -> s.id().equals(id))).hasSize(1);
    assertThat(reopened.start().session().id()).isNotEqualTo(id);
  }

  @Example
  void anOpenSessionNeverWrittenIsTheNewestAndSaysNoAge() {
    var a = Agent.starting("", Session.Mode.ASK).library(SessionLibrary.EMPTY.now(NOW));
    var entries = ProjectSessions.latest(a, ProjectSessions.SHOWN).entries();
    assertThat(entries).hasSize(1);
    assertThat(entries.getFirst().at()).isEqualTo(Long.MAX_VALUE);
  }
}
