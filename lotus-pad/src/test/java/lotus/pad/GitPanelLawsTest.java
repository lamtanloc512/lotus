package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.git.Git;
import lotus.git.Patch;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The git panel's pure parts: how it groups a status, which names make a branch, and what Commit needs. */
class GitPanelLawsTest {

    @Provide
    Arbitrary<Git.Entry> entry() {
        var path = Arbitraries.strings().withCharRange('a', 'e').ofMinLength(1).ofMaxLength(4);
        var index = Arbitraries.of(Git.Change.UNMODIFIED, Git.Change.MODIFIED, Git.Change.ADDED, Git.Change.DELETED);
        var worktree = Arbitraries.of(Git.Change.UNMODIFIED, Git.Change.MODIFIED, Git.Change.DELETED);
        var changed = Combinators.combine(path, index, worktree).as((p, i, w) -> {
            try {
                return Optional.of((Git.Entry) new Git.Changed(p, i, w));
            } catch (IllegalArgumentException e) { // a pair git never prints
                return Optional.<Git.Entry>empty();
            }
        }).filter(Optional::isPresent).map(Optional::get);
        return Arbitraries.oneOf(
                changed,
                path.map(Git.Untracked::new),
                path.map(Git.Ignored::new),
                path.map(p -> new Git.Unmerged(p, Git.Conflict.BOTH_MODIFIED)));
    }

    @Provide
    Arbitrary<Git.Status> status() {
        return entry().list().ofMaxSize(12).map(l -> new Git.Status(new Git.Head("0".repeat(40), "main", "", 0, 0), l));
    }

    /** Law: every entry but an ignored one is listed; staged lists exactly the staged, changes exactly the unstaged. */
    @Property
    void theGroupsCoverTheStatusAndNothingElse(@ForAll("status") Git.Status status) {
        var lists = GitPanel.lists(status);
        var all = new ArrayList<Git.Entry>();
        all.addAll(lists.conflicts());
        all.addAll(lists.staged());
        all.addAll(lists.unstaged());
        for (var e : status.entries()) {
            assertThat(all.contains(e)).isEqualTo(!(e instanceof Git.Ignored));
        }
        assertThat(lists.staged()).isEqualTo(status.entries().stream().filter(Git.Entry::staged).toList());
        assertThat(lists.unstaged()).isEqualTo(status.entries().stream().filter(Git.Entry::unstaged).toList());
        assertThat(lists.conflicts()).allMatch(e -> e instanceof Git.Unmerged);
    }

    /**
     * Law: a discard touches only what it was asked about and only changes that are not staged: each untracked file
     * asked is deleted, each tracked file asked with an unstaged change goes back to the index, and nothing else (no
     * conflict, no ignored file, no file with only a staged change, nothing twice).
     */
    @Property
    void aDiscardTakesOnlyUnstagedChangesOfThePathsAsked(@ForAll("status") Git.Status status,
                                                         @ForAll("paths") List<String> asked) {
        var plan = GitPanel.discarding(status, asked);
        var expectedTracked = new ArrayList<String>();
        var expectedUntracked = new ArrayList<String>();
        for (var e : status.entries()) {
            var path = GitPanel.pathOf(e);
            if (!asked.contains(path)) {
                continue;
            }
            if (e instanceof Git.Untracked) {
                expectedUntracked.add(path);
            } else if (e instanceof Git.Changed || e instanceof Git.Renamed) {
                if (e.unstaged()) {
                    expectedTracked.add(path);
                }
            }
        }
        assertThat(plan.tracked()).isEqualTo(expectedTracked);
        assertThat(plan.untracked()).isEqualTo(expectedUntracked);
        assertThat(plan.size()).isEqualTo(expectedTracked.size() + expectedUntracked.size());
        assertThat(plan.isEmpty()).isEqualTo(plan.size() == 0);
    }

    /** Law: what the confirmation asks names one file by its name, several by their count; a lone untracked file is deleted. */
    @Property
    void theConfirmationSaysWhatIsLost(@ForAll("status") Git.Status status) {
        var plan = GitPanel.discarding(status, status.entries().stream().map(GitPanel::pathOf).toList());
        if (plan.isEmpty()) {
            return;
        }
        var title = GitPanel.askTitle(plan);
        if (plan.size() > 1) {
            assertThat(title).isEqualTo("Discard changes to " + plan.size() + " files?");
        } else {
            assertThat(title).startsWith(plan.tracked().isEmpty() ? "Delete " : "Discard changes to ");
        }
        assertThat(GitPanel.askDetail(plan)).contains("for good");
    }

    @Provide
    Arbitrary<List<String>> paths() {
        return Arbitraries.strings().withCharRange('a', 'e').ofMinLength(1).ofMaxLength(4).list().ofMaxSize(8);
    }

    /** Law: a name the panel takes is one the command line arguments take too. */
    @Property
    void aValidBranchNameIsAnArgument(@ForAll String name) {
        if (GitPanel.validBranch(name)) {
            assertThatCode(() -> Git.Args.switchTo(name, true)).doesNotThrowAnyException();
        }
    }

    @Example
    void branchNames() {
        assertThat(List.of("main", "feature/x", "lotus/1700", "fix-42")).allMatch(GitPanel::validBranch);
        assertThat(List.of("", " ", "-f", "a..b", "a b", "a~1", "x.lock", "a/", "/a", "a//b", "HEAD", "@", "a@{1}",
                "what?", "a:b")).noneMatch(GitPanel::validBranch);
    }

    /** Law: Commit never runs with nothing to commit, a blank message (but when amending), a conflict, or while busy. */
    @Property
    void commitNeedsSomethingAndAMessage(@ForAll("status") Git.Status status, @ForAll String message,
                                         @ForAll boolean amend, @ForAll boolean busy) {
        var repo = Optional.of(Changes.Repo.of(java.nio.file.Path.of("/r"), status, List.of(), Optional.empty()));
        var s = GitPanel.State.EMPTY.shown(true).message(message).amend(amend).busy(busy);
        boolean ok = GitPanel.canCommit(s, repo);
        if (ok) {
            assertThat(busy).isFalse();
            assertThat(status.entries()).noneMatch(e -> e instanceof Git.Unmerged);
            if (!amend) {
                assertThat(message).isNotBlank();
                assertThat(status.entries()).anyMatch(Git.Entry::staged);
            }
        }
        assertThat(GitPanel.canCommit(s, Optional.empty())).isFalse();
    }

    /** Law: one hunk of a patch is that hunk alone. */
    @Property
    void oneHunkIsThatHunk(@ForAll("lines") List<String> lines, @ForAll("lines") List<String> other) {
        var a = String.join("\n", lines) + "\n";
        var b = String.join("\n", other) + "\n";
        var script = lotus.agent.Diff.lines(a, b);
        var patchLines = script.stream().map(l -> new Patch.Line(switch (l.kind()) {
            case SAME -> Patch.Kind.SAME;
            case ADDED -> Patch.Kind.ADDED;
            case REMOVED -> Patch.Kind.REMOVED;
        }, l.text(), true)).toList();
        var patch = Patch.of(patchLines, 1);
        for (int i = 0; i < patch.hunks().size(); i++) {
            assertThat(GitPanel.hunk(patch, i).hunks()).containsExactly(patch.hunks().get(i));
        }
    }

    @Provide
    Arbitrary<List<String>> lines() {
        return Arbitraries.of("a", "b", "c", "d").list().ofMaxSize(8);
    }

    /**
     * Law: however the changes are grouped, conflicts are a group of their own and come first, no group is empty,
     * and every entry but an ignored one is in a group: with staged and unstaged as {@link GitPanel#lists} says,
     * otherwise in exactly one, untracked files apart from tracked ones when grouped so.
     */
    @Property
    void everyGroupingCoversTheStatus(@ForAll("status") Git.Status status, @ForAll GitPanel.Grouping grouping) {
        var sections = GitPanel.sections(status, grouping);
        assertThat(sections).allMatch(x -> !x.entries().isEmpty());
        var conflicts = sections.stream().filter(x -> x.side() == GitPanel.Side.CONFLICT).toList();
        assertThat(conflicts).hasSizeLessThanOrEqualTo(1);
        conflicts.forEach(c -> {
            assertThat(sections.getFirst()).isEqualTo(c);
            assertThat(c.entries()).allMatch(e -> e instanceof Git.Unmerged);
        });
        if (grouping == GitPanel.Grouping.STAGED) {
            var lists = GitPanel.lists(status);
            assertThat(sections.stream().filter(x -> x.side() == GitPanel.Side.STAGED).flatMap(x -> x.entries().stream()))
                    .containsExactlyElementsOf(lists.staged());
            assertThat(sections.stream().filter(x -> x.side() == GitPanel.Side.UNSTAGED).flatMap(x -> x.entries().stream()))
                    .containsExactlyElementsOf(lists.unstaged());
            return;
        }
        var listed = sections.stream().flatMap(x -> x.entries().stream()).toList();
        assertThat(listed).containsExactlyInAnyOrderElementsOf(status.entries().stream()
                .filter(e -> !(e instanceof Git.Ignored)).toList());
        assertThat(sections).filteredOn(x -> x.side() != GitPanel.Side.CONFLICT)
                .allMatch(x -> x.side() == GitPanel.Side.BOTH);
        if (grouping == GitPanel.Grouping.TRACKED) {
            sections.stream().filter(x -> x.key().equals("untracked"))
                    .forEach(x -> assertThat(x.entries()).allMatch(e -> e instanceof Git.Untracked));
            sections.stream().filter(x -> x.key().equals("tracked"))
                    .forEach(x -> assertThat(x.entries()).noneMatch(e -> e instanceof Git.Untracked));
        }
    }

    /**
     * Law: a box is ticked only when every file of it is wholly staged, empty only when none is staged at all, and
     * pressing it unstages exactly when it is ticked, naming each of its files.
     */
    @Property
    void theBoxSaysHowMuchIsStagedAndTogglesIt(@ForAll("status") Git.Status status) {
        var entries = status.entries().stream().filter(e -> !(e instanceof Git.Ignored) && !(e instanceof Git.Unmerged))
                .toList();
        var check = GitPanel.check(entries);
        var paths = entries.stream().map(GitPanel::pathOf).toList();
        switch (check) {
            case ALL -> {
                assertThat(entries).isNotEmpty().allMatch(e -> e.staged() && !e.unstaged());
                assertThat(GitPanel.toggle(entries)).isEqualTo(new GitPanel.Unstage(paths));
            }
            case NONE -> {
                assertThat(entries).noneMatch(Git.Entry::staged);
                assertThat(GitPanel.toggle(entries)).isEqualTo(new GitPanel.Stage(paths));
            }
            case SOME -> {
                assertThat(entries).anyMatch(Git.Entry::staged);
                assertThat(entries).anyMatch(e -> !e.staged() || e.unstaged());
                assertThat(GitPanel.toggle(entries)).isEqualTo(new GitPanel.Stage(paths));
            }
        }
    }

    @Provide
    Arbitrary<Git.Head> head() {
        var oid = Arbitraries.of("", "1".repeat(40));
        var branch = Arbitraries.of("", "main", "feature/x");
        var upstream = Arbitraries.of("", "origin/main", "fork/topic");
        var count = Arbitraries.integers().between(0, 3);
        return Combinators.combine(oid, branch, upstream, count, count).as((o, b, u, a, z) -> u.isEmpty()
                ? new Git.Head(o, b, "", 0, 0) : new Git.Head(o, b, u, a, z));
    }

    /**
     * Law: the sync button pulls when the upstream is ahead, pushes when only the branch is, fetches when they agree,
     * publishes a branch without an upstream when there is a remote, and is not there on a detached or empty HEAD; a
     * push goes to the upstream's remote, else to the one given.
     */
    @Property
    void theSyncButtonFollowsTheBranch(@ForAll("head") Git.Head head, @ForAll boolean remote) {
        var origin = remote ? Optional.of(new Git.Remote("origin", "git@example.com:o/r.git")) : Optional.<Git.Remote>empty();
        var sync = GitPanel.sync(head, origin);
        if (head.branch().isEmpty() || head.oid().isEmpty()) {
            assertThat(sync).isEmpty();
            return;
        }
        if (head.upstream().isEmpty()) {
            assertThat(sync).isEqualTo(remote ? Optional.of(GitPanel.Sync.PUBLISH) : Optional.empty());
            assertThat(GitPanel.remoteOf(head, origin)).isEqualTo(origin.map(Git.Remote::name));
            return;
        }
        var expected = head.behind() > 0 ? GitPanel.Sync.PULL : head.ahead() > 0 ? GitPanel.Sync.PUSH : GitPanel.Sync.FETCH;
        assertThat(sync).contains(expected);
        assertThat(GitPanel.remoteOf(head, origin)).contains(head.upstream().substring(0, head.upstream().indexOf('/')));
    }
}
