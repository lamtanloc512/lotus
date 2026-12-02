package lotus.git;

import static lotus.git.Repos.git;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lotus.git.Git.Compare;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.AddLifecycleHook;
import net.jqwik.api.lifecycle.LifecycleContext;
import net.jqwik.api.lifecycle.SkipExecutionHook;

/**
 * The engine tied to the pure core: for generated small histories of edits to one file, what git diffs against the
 * previous commit is a {@link Patch} that turns the old text into the new one, from the working tree and from the
 * index, and the {@link Gutter} marks of its zero-context diff agree with a line-by-line comparison of the two texts.
 * Skipped without git.
 */
class GitCliPropertyTest {

    /** Skips a property when git does not run. */
    public static final class NeedsGit implements SkipExecutionHook {
        @Override
        public SkipResult shouldBeSkipped(LifecycleContext context) {
            return Repos.gitRuns() ? SkipResult.doNotSkip() : SkipResult.skip("git is not runnable");
        }
    }

    /** A text of up to 8 lines from a small alphabet, so lines repeat; the last may lack its line break. */
    private static Arbitrary<String> texts() {
        var line = Arbitraries.of("a", "b", "c", "d", "", "x y", "é漢", "-", "+", "@@ -1 +1 @@", "\\ No newline");
        return Combinators.combine(line.list().ofMaxSize(8), Arbitraries.of(true, false)).as((lines, end) -> {
            var text = String.join("\n", lines);
            return lines.isEmpty() || !end ? text : text + "\n";
        });
    }

    @Provide
    Arbitrary<List<String>> histories() {
        return texts().list().ofMinSize(2).ofMaxSize(4);
    }

    @Property(tries = 40)
    @AddLifecycleHook(NeedsGit.class)
    void theDiffAgainstThePreviousCommitTurnsTheOldTextIntoTheNew(@ForAll("histories") List<String> versions,
                                                                  @ForAll @IntRange(max = 4) int context)
            throws IOException {
        var dir = Files.createTempDirectory("lotus-git-history");
        try {
            var repo = Repos.init(dir.resolve("repo"));
            var engine = Repos.engine();
            var file = repo.resolve("f.txt");
            for (var version : versions.subList(0, versions.size() - 1)) {
                Repos.commit(repo, "f.txt", version);
            }
            var old = versions.get(versions.size() - 2);
            var fresh = versions.get(versions.size() - 1);
            Repos.write(file, fresh);

            assertThat(engine.show(repo, Git.Rev.HEAD, "f.txt")).contains(old);
            var fromDisk = engine.diff(repo, Compare.HEAD, "f.txt", context);
            assertThat(fromDisk.apply(old)).as("working tree against HEAD").contains(fresh);
            assertThat(engine.diff(repo, Compare.UNSTAGED, "f.txt", context)).isEqualTo(fromDisk);
            git(repo, "add", "f.txt");
            assertThat(engine.show(repo, Git.Rev.INDEX, "f.txt")).contains(fresh);
            assertThat(engine.diff(repo, Compare.STAGED, "f.txt", context).apply(old)).as("index against HEAD")
                    .contains(fresh);
            assertThat(engine.diff(repo, Compare.UNSTAGED, "f.txt", context)).isEqualTo(Patch.NONE);

            var marks = Gutter.marks(engine.diff(repo, Compare.HEAD, "f.txt", 0));
            assertThat(marks.isEmpty()).isEqualTo(old.equals(fresh));
            assertMarksAgreeWithComparison(marks, Patch.lines(old), Patch.lines(fresh));
        } finally {
            Repos.delete(dir);
        }
    }

    /**
     * Lines no mark covers are the lines the two texts share, in order, and there are as many of them as the longest
     * common subsequence has (git's diff is minimal on texts this small); the marked lines are the rest of the new
     * text.
     */
    private static void assertMarksAgreeWithComparison(List<Gutter.Mark> marks, List<Patch.Line> old,
                                                       List<Patch.Line> fresh) {
        var marked = new boolean[fresh.size()];
        for (var m : marks) {
            assertThat(m.to()).isLessThanOrEqualTo(fresh.size());
            for (int k = m.from(); k < m.to(); k++) {
                marked[k] = true;
            }
        }
        var kept = new ArrayList<Patch.Line>();
        int markedCount = 0;
        for (int k = 0; k < fresh.size(); k++) {
            if (marked[k]) {
                markedCount++;
            } else {
                kept.add(fresh.get(k));
            }
        }
        assertThat(isSubsequence(kept, old)).as("unmarked lines %s are in the old text %s", kept, old).isTrue();
        assertThat(kept).hasSize(commonLength(old, fresh));
        assertThat(markedCount + kept.size()).isEqualTo(fresh.size());
        boolean removedSomething = old.size() > kept.size();
        assertThat(marks.stream().anyMatch(m -> m.kind() == Gutter.Kind.REMOVED || m.kind() == Gutter.Kind.MODIFIED))
                .isEqualTo(removedSomething);
    }

    private static boolean isSubsequence(List<Patch.Line> part, List<Patch.Line> whole) {
        int at = 0;
        for (var line : whole) {
            if (at < part.size() && part.get(at).equals(line)) {
                at++;
            }
        }
        return at == part.size();
    }

    private static int commonLength(List<Patch.Line> a, List<Patch.Line> b) {
        var table = new int[a.size() + 1][b.size() + 1];
        for (int i = a.size() - 1; i >= 0; i--) {
            for (int j = b.size() - 1; j >= 0; j--) {
                table[i][j] = a.get(i).equals(b.get(j)) ? table[i + 1][j + 1] + 1
                        : Math.max(table[i + 1][j], table[i][j + 1]);
            }
        }
        return table[0][0];
    }
}
