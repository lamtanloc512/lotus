package lotus.studio.domain.git;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.studio.domain.editor.Tab;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/**
 * Git's pure rules: the status machine, the marks following edits, and how the page groups a
 * status.
 */
class GitRulesLawsTest {

  // ---- the status machine -------------------------------------------------------------------

  /** What happens to the machine: a change wanted now or quietly, the wait over, a read ended. */
  enum Event {
    WANT_NOW,
    WANT_QUIET,
    DUE,
    ENDED
  }

  /**
   * Law: at most one read runs at a time; a read ends only when one runs; and a change wanted while
   * a read runs is never lost: once everything settles, a read began after the last change.
   */
  @Property(tries = 2000)
  void oneReadAtATimeAndNoChangeLost(@ForAll List<Event> events) {
    var run = GitState.Run.IDLE;
    int running = 0;
    boolean due = false;
    boolean changedSinceRead = false;
    for (var e : events) {
      Map.Entry<GitState.Run, GitRules.Step> step;
      switch (e) {
        case WANT_NOW, WANT_QUIET -> {
          changedSinceRead = true;
          step = GitRules.want(run, e == Event.WANT_NOW);
        }
        case DUE -> {
          if (!due) {
            continue;
          }
          due = false;
          step = GitRules.due(run);
        }
        case ENDED -> {
          if (running == 0) {
            continue;
          }
          running--;
          step = GitRules.ended(run);
        }
        default -> throw new AssertionError();
      }
      run = step.getKey();
      switch (step.getValue()) {
        case READ -> {
          running++;
          changedSinceRead = false;
        }
        case WAIT -> due = true;
        case NOTHING -> {}
      }
      assertThat(running).isLessThanOrEqualTo(1);
    }
    for (int i = 0; i < 4 && (running > 0 || due); i++) {
      Map.Entry<GitState.Run, GitRules.Step> step;
      if (running > 0) {
        running--;
        step = GitRules.ended(run);
      } else {
        due = false;
        step = GitRules.due(run);
      }
      run = step.getKey();
      if (step.getValue() == GitRules.Step.READ) {
        running++;
        changedSinceRead = false;
      } else if (step.getValue() == GitRules.Step.WAIT) {
        due = true;
      }
    }
    assertThat(changedSinceRead).isFalse();
    assertThat(run).isEqualTo(GitState.Run.IDLE);
  }

  // ---- marks --------------------------------------------------------------------------------

  @Provide
  Arbitrary<String> texts() {
    return Arbitraries.strings().withChars("ab\n").ofMaxLength(14);
  }

  private static final Path FILE = Path.of("/r/a.txt");

  private static Tab.Doc doc(Rope text) {
    return Tab.Doc.read(FILE, text, "\n", "UTF-8");
  }

  /** The base back from {@code text}: each mark's buffer lines put back as its base lines. */
  private static List<String> undo(List<Gutter.Mark> marks, String base, String text) {
    var b = LineDiff.split(base);
    var t = LineDiff.split(text);
    var out = new ArrayList<String>();
    int at = 0;
    for (var m : marks) {
      out.addAll(t.subList(at, Math.min(m.from(), t.size())));
      out.addAll(b.subList(m.baseFrom(), m.baseTo()));
      at = m.to();
    }
    if (at < t.size()) {
      out.addAll(t.subList(at, t.size()));
    }
    return out;
  }

  /** Law: the marks of a diff put back give the base. */
  @Property(tries = 1000)
  void marksPutBackGiveTheBase(@ForAll("texts") String base, @ForAll("texts") String text) {
    assertThat(undo(GitRules.marks(base, text), base, text)).isEqualTo(LineDiff.split(base));
  }

  private static String withoutFinalBreak(String text) {
    return text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
  }

  /**
   * Law: the edit read from two versions of a rope, passing over what they share, is the one read
   * from their strings.
   */
  @Property(tries = 2000)
  void aRopeEditIsTheStringEdit(
      @ForAll("texts") String text, @ForAll("texts") String put, @ForAll int seed) {
    var r = Rope.of(text);
    int from = Math.floorMod(seed, text.length() + 1);
    int to = from + Math.floorMod(seed >>> 8, text.length() - from + 1);
    var e = r.replace(from, to, Rope.of(put));
    assertThat(GitRules.edit(r, e))
        .isEqualTo(Gutter.Edit.between(withoutFinalBreak(text), withoutFinalBreak(e.toString())));
    assertThat(GitRules.edit(Rope.of(text), Rope.of(put)))
        .isEqualTo(Gutter.Edit.between(withoutFinalBreak(text), withoutFinalBreak(put)));
  }

  /**
   * Law: following an edit of an open file keeps its marks ordered and apart and asks for them to
   * be made exact; a text that did not change keeps its marks as they were and asks nothing.
   */
  @Property(tries = 2000)
  void followingAnEditMovesTheMarks(
      @ForAll("texts") String base,
      @ForAll("texts") String text,
      @ForAll("texts") String put,
      @ForAll int seed) {
    var before = doc(Rope.of(text));
    var start =
        GitState.NONE.files(
            Map.of(FILE, new Base.Based(Rope.of(base), GitRules.marks(base, text))));
    int from = Math.floorMod(seed, text.length() + 1);
    int to = from + Math.floorMod(seed >>> 8, text.length() - from + 1);
    var after = before.text(before.text().replace(from, to, Rope.of(put)));
    var followed = GitRules.follow(start, List.of(before), List.of(after));
    var known = (Base.Based) followed.state().files().get(FILE);
    var marks = known.marks();
    for (int i = 1; i < marks.size(); i++) {
      assertThat(marks.get(i).from()).isGreaterThan(marks.get(i - 1).to());
    }
    if (!after.text().equals(before.text()) && !after.text().toString().equals(base)) {
      assertThat(followed.settle()).containsExactly(after);
    }
    var still = GitRules.follow(start, List.of(before), List.of(before));
    assertThat(still.state().files()).isEqualTo(start.files());
    assertThat(still.settle()).isEmpty();
  }

  /** Law: a file opened asks for its base once; one closed is dropped. */
  @Property
  void openedAsksClosedDrops(@ForAll("texts") String text) {
    var d = doc(Rope.of(text));
    var opened = GitRules.follow(GitState.NONE, List.of(), List.of(d));
    assertThat(opened.ask()).containsExactly(d);
    assertThat(opened.state().files()).containsEntry(FILE, new Base.Asked());
    var asked = GitRules.follow(opened.state(), List.of(d), List.of(d));
    assertThat(asked.ask()).isEmpty();
    var closed = GitRules.follow(opened.state(), List.of(d), List.of());
    assertThat(closed.state().files()).isEmpty();
  }

  // ---- the page -----------------------------------------------------------------------------

  @Provide
  Arbitrary<Git.Entry> entry() {
    var path = Arbitraries.strings().withCharRange('a', 'e').ofMinLength(1).ofMaxLength(4);
    var index =
        Arbitraries.of(
            Git.Change.UNMODIFIED, Git.Change.MODIFIED, Git.Change.ADDED, Git.Change.DELETED);
    var worktree = Arbitraries.of(Git.Change.UNMODIFIED, Git.Change.MODIFIED, Git.Change.DELETED);
    var changed =
        Combinators.combine(path, index, worktree)
            .as((p, i, w) -> {
              try {
                return Optional.of((Git.Entry) new Git.Changed(p, i, w));
              } catch (IllegalArgumentException e) {
                return Optional.<Git.Entry>empty();
              }
            })
            .filter(Optional::isPresent)
            .map(Optional::get);
    return Arbitraries.oneOf(
        changed,
        path.map(Git.Untracked::new),
        path.map(Git.Ignored::new),
        path.map(p -> new Git.Unmerged(p, Git.Conflict.BOTH_MODIFIED)));
  }

  @Provide
  Arbitrary<Git.Status> status() {
    return entry()
        .list()
        .ofMaxSize(12)
        .map(l -> new Git.Status(new Git.Head("0".repeat(40), "main", "", 0, 0), l));
  }

  /**
   * Law: whatever the grouping, every entry but the ignored ones is in a group, and no ignored one
   * is; split by side, an entry changed on both sides is in both groups.
   */
  @Property
  void everyChangeIsInAGroup(
      @ForAll("status") Git.Status status, @ForAll GitPage.Grouping grouping) {
    var sections = GitRules.sections(status, grouping);
    var listed = new ArrayList<Git.Entry>();
    sections.forEach(s -> listed.addAll(s.entries()));
    for (var e : status.entries()) {
      if (e instanceof Git.Ignored) {
        assertThat(listed).doesNotContain(e);
      } else {
        assertThat(listed).contains(e);
      }
    }
    assertThat(sections).allMatch(s -> !s.entries().isEmpty());
    if (grouping == GitPage.Grouping.STAGED) {
      for (var e : status.entries()) {
        if (e.staged() && e.unstaged()) {
          assertThat(listed.stream().filter(e::equals).count())
              .isEqualTo(2 * status.entries().stream().filter(e::equals).count());
        }
      }
    }
  }

  /** Law: the box of all-staged files unstages them; any other stages them. */
  @Property
  void theBoxMovesAcross(@ForAll("status") Git.Status status) {
    var entries =
        status.entries().stream()
            .filter(e -> !(e instanceof Git.Ignored || e instanceof Git.Unmerged))
            .toList();
    var press = GitRules.toggle(entries);
    if (GitRules.check(entries) == GitRules.Check.ALL) {
      assertThat(press).isInstanceOf(GitPageMessage.Unstage.class);
    } else {
      assertThat(press).isInstanceOf(GitPageMessage.Stage.class);
    }
  }

  /**
   * Law: a discard names only paths asked for and listed, each once; it never names a conflict, an
   * ignored file or a path whose only change is staged; asked for every path, it names every
   * untracked one and every tracked one with a change not staged.
   */
  @Property
  void aDiscardNeverTouchesWhatIsStagedOrInConflict(
      @ForAll("status") Git.Status status, @ForAll List<Boolean> picks) {
    var all = status.entries().stream().map(GitRules::pathOf).distinct().toList();
    var asked = new ArrayList<String>();
    for (int i = 0; i < all.size(); i++) {
      if (i >= picks.size() || picks.get(i)) {
        asked.add(all.get(i));
      }
    }
    var plan = GitRules.discarding(status, asked);
    var named = new ArrayList<String>(plan.tracked());
    named.addAll(plan.untracked());
    assertThat(named).doesNotHaveDuplicates();
    assertThat(asked).containsAll(named);
    assertThat(plan.size()).isEqualTo(named.size());
    assertThat(plan.isEmpty()).isEqualTo(named.isEmpty());
    for (var e : status.entries()) {
      var path = GitRules.pathOf(e);
      boolean first =
          status.entries().stream()
                  .filter(x -> GitRules.pathOf(x).equals(path))
                  .findFirst()
                  .orElseThrow()
              == e;
      if (!first) {
        continue;
      }
      boolean drops =
          e instanceof Git.Untracked
              || (e instanceof Git.Changed || e instanceof Git.Renamed) && e.unstaged();
      assertThat(named.contains(path)).isEqualTo(drops && asked.contains(path));
      if (e instanceof Git.Untracked) {
        assertThat(plan.tracked()).doesNotContain(path);
      }
    }
  }

  /** Law: a name with a space, a {@code ..} or a leading dash is never a branch. */
  @Property
  void badBranchNamesAreRefused(@ForAll("names") String name) {
    assertThat(GitRules.validBranch(name + " x")).isFalse();
    assertThat(GitRules.validBranch(name + "..x")).isFalse();
    assertThat(GitRules.validBranch("-" + name)).isFalse();
  }

  @Provide
  Arbitrary<String> names() {
    return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8);
  }
}
