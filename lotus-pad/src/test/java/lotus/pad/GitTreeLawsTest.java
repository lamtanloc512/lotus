package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The git page's tree of folders: what it lists, what a folder holds, what folding hides, and lone folders. */
class GitTreeLawsTest {

    @Provide
    Arbitrary<List<String>> paths() {
        var segment = Arbitraries.of("a", "b", "src", "main", "x.txt", "é", "a b");
        return segment.list().ofMinSize(1).ofMaxSize(4).map(l -> String.join("/", l)).list().ofMaxSize(14);
    }

    private static List<GitTree.Row<String>> rows(List<String> paths, Set<String> folded) {
        return GitTree.rows(paths, Function.identity(), folded);
    }

    private static String path(GitTree.Row<String> r) {
        return switch (r) {
            case GitTree.Folder<String> f -> f.path();
            case GitTree.Leaf<String> l -> l.item();
        };
    }

    /** Law: with nothing folded, every item is one leaf, named by the end of its path, and every row is open. */
    @Property
    void nothingFoldedListsEveryItemOnce(@ForAll("paths") List<String> paths) {
        var rows = rows(paths, Set.of());
        var leaves = rows.stream().filter(r -> r instanceof GitTree.Leaf<String>).map(r -> (GitTree.Leaf<String>) r)
                .toList();
        assertThat(leaves).extracting(GitTree.Leaf::item).containsExactlyInAnyOrderElementsOf(paths);
        assertThat(leaves).allMatch(l -> l.item().equals(l.name()) || l.item().endsWith("/" + l.name()));
        assertThat(rows).allMatch(r -> !(r instanceof GitTree.Folder<String> f) || f.open());
    }

    /**
     * Law: a folder holds exactly the items under its path; the rows under it are deeper and under its path; a
     * row at depth 0 is at the top, and a row one deeper than a folder that comes right after it is inside it.
     */
    @Property
    void aFolderHoldsWhatIsUnderIt(@ForAll("paths") List<String> paths) {
        var rows = rows(paths, Set.of());
        for (int i = 0; i < rows.size(); i++) {
            if (!(rows.get(i) instanceof GitTree.Folder<String> f)) {
                continue;
            }
            assertThat(f.items()).containsExactlyInAnyOrderElementsOf(paths.stream()
                    .filter(p -> p.startsWith(f.path() + "/")).toList());
            assertThat(f.path()).endsWith(f.name());
            int j = i + 1;
            var inside = new ArrayList<String>();
            while (j < rows.size() && rows.get(j).depth() > f.depth()) {
                assertThat(path(rows.get(j))).startsWith(f.path() + "/");
                if (rows.get(j) instanceof GitTree.Leaf<String> l) {
                    inside.add(l.item());
                }
                j++;
            }
            assertThat(inside).containsExactlyElementsOf(f.items());
        }
        if (!rows.isEmpty()) {
            assertThat(rows.getFirst().depth()).isZero();
        }
        for (int i = 1; i < rows.size(); i++) {
            assertThat(rows.get(i).depth()).isLessThanOrEqualTo(rows.get(i - 1).depth()
                    + (rows.get(i - 1) instanceof GitTree.Folder<String> ? 1 : 0));
        }
    }

    /** Law: folding a folder closes it and hides exactly the rows under it; the rest stays as it was. */
    @Property
    void foldingHidesExactlyAFoldersRows(@ForAll("paths") List<String> paths, @ForAll int pick) {
        var open = rows(paths, Set.of());
        var folders = open.stream().filter(r -> r instanceof GitTree.Folder<String>).map(r -> (GitTree.Folder<String>) r)
                .toList();
        if (folders.isEmpty()) {
            return;
        }
        var f = folders.get(Math.floorMod(pick, folders.size()));
        var folded = rows(paths, Set.of(f.path()));
        var expected = new ArrayList<GitTree.Row<String>>();
        boolean hiding = false;
        for (var r : open) {
            if (hiding && r.depth() > f.depth()) {
                continue;
            }
            hiding = false;
            if (r.equals(f)) {
                expected.add(new GitTree.Folder<>(f.path(), f.name(), f.depth(), f.items(), false));
                hiding = true;
            } else {
                expected.add(r);
            }
        }
        assertThat(folded).isEqualTo(expected);
    }

    /** Law: no folder's only child is one folder: a chain of lone folders is one row. */
    @Property
    void loneFoldersAreOneRow(@ForAll("paths") List<String> paths) {
        var rows = rows(paths, Set.of());
        for (int i = 0; i < rows.size(); i++) {
            if (!(rows.get(i) instanceof GitTree.Folder<String> f)) {
                continue;
            }
            var children = new ArrayList<GitTree.Row<String>>();
            for (int j = i + 1; j < rows.size() && rows.get(j).depth() > f.depth(); j++) {
                if (rows.get(j).depth() == f.depth() + 1) {
                    children.add(rows.get(j));
                }
            }
            assertThat(children.size() == 1 && children.getFirst() instanceof GitTree.Folder<String>).isFalse();
        }
    }

    @Example
    void foldersComeFirstAndLoneOnesJoin() {
        var rows = rows(List.of("README.md", "src/main/java/A.java", "src/main/java/B.java", "src/test/T.java", "a.txt"),
                new HashSet<>());
        assertThat(rows).extracting(GitTreeLawsTest::path, GitTree.Row::depth).containsExactly(
                org.assertj.core.groups.Tuple.tuple("src", 0),
                org.assertj.core.groups.Tuple.tuple("src/main/java", 1),
                org.assertj.core.groups.Tuple.tuple("src/main/java/A.java", 2),
                org.assertj.core.groups.Tuple.tuple("src/main/java/B.java", 2),
                org.assertj.core.groups.Tuple.tuple("src/test", 1),
                org.assertj.core.groups.Tuple.tuple("src/test/T.java", 2),
                org.assertj.core.groups.Tuple.tuple("README.md", 0),
                org.assertj.core.groups.Tuple.tuple("a.txt", 0));
        assertThat(((GitTree.Folder<String>) rows.get(1)).name()).isEqualTo("main/java");
    }
}
