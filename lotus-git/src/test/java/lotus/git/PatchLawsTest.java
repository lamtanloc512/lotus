package lotus.git;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.git.Patch.Hunk;
import lotus.git.Patch.Kind;
import lotus.git.Patch.Line;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/**
 * Hunks built from a line script are ordered, stay inside both texts, carry every change and apply; a patch reads
 * back what it prints.
 */
class PatchLawsTest {

    @Provide
    Arbitrary<List<Line>> scripts() {
        return Scripts.scripts();
    }

    @Provide
    Arbitrary<List<Line>> unchanged() {
        return Scripts.unchanged();
    }

    @Provide
    Arbitrary<String> paths() {
        return Arbitraries.of("a", "b c", "\"", "\\", "é", "漢", "😀", "\t", "\n", "/", "x.txt", "'", "\u007f")
                .list().ofMinSize(1).ofMaxSize(5).map(l -> String.join("", l));
    }

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab \n\r\té").ofMaxLength(40);
    }

    /** Where in {@code script} a hunk's lines start, found from its two starts; -1 when they name no position. */
    static int placement(List<Line> script, Hunk h) {
        int oldFrom = Scripts.from(h.oldStart(), h.oldCount());
        int newFrom = Scripts.from(h.newStart(), h.newCount());
        int oldBefore = 0;
        int newBefore = 0;
        for (int s = 0; s <= script.size(); s++) {
            if (oldBefore == oldFrom && newBefore == newFrom) {
                return s;
            }
            if (s < script.size()) {
                oldBefore += Scripts.onOldSide(script.get(s)) ? 1 : 0;
                newBefore += Scripts.onNewSide(script.get(s)) ? 1 : 0;
            }
        }
        return -1;
    }

    @Property(tries = 1000)
    void hunksAreOrderedAndNeverOverlap(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        int oldEnd = -1;
        int newEnd = -1;
        for (var h : Patch.of(script, context).hunks()) {
            int oldFrom = Scripts.from(h.oldStart(), h.oldCount());
            int newFrom = Scripts.from(h.newStart(), h.newCount());
            assertThat(oldFrom).as("old side of %s", h).isGreaterThan(oldEnd);
            assertThat(newFrom).as("new side of %s", h).isGreaterThan(newEnd);
            oldEnd = oldFrom + h.oldCount();
            newEnd = newFrom + h.newCount();
        }
    }

    /** Each hunk is the script's lines at the position its {@code @@} header names, so it sits inside both texts. */
    @Property(tries = 1000)
    void hunksStayInsideBothTexts(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        var oldLines = Patch.lines(Scripts.oldText(script));
        var newLines = Patch.lines(Scripts.newText(script));
        for (var h : Patch.of(script, context).hunks()) {
            int s = placement(script, h);
            assertThat(s).as("position of %s", h).isNotNegative();
            assertThat(script.subList(s, Math.min(script.size(), s + h.lines().size()))).isEqualTo(h.lines());
            int oldFrom = Scripts.from(h.oldStart(), h.oldCount());
            int newFrom = Scripts.from(h.newStart(), h.newCount());
            assertThat(oldFrom + h.oldCount()).isLessThanOrEqualTo(oldLines.size());
            assertThat(newFrom + h.newCount()).isLessThanOrEqualTo(newLines.size());
            assertThat(Scripts.side(h.lines(), Scripts::onOldSide))
                    .isEqualTo(oldLines.subList(oldFrom, oldFrom + h.oldCount()));
            assertThat(Scripts.side(h.lines(), Scripts::onNewSide))
                    .isEqualTo(newLines.subList(newFrom, newFrom + h.newCount()));
        }
    }

    @Property(tries = 1000)
    void everyChangeIsInAHunk(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        var covered = new boolean[script.size()];
        for (var h : Patch.of(script, context).hunks()) {
            int s = placement(script, h);
            for (int k = 0; k < h.lines().size(); k++) {
                covered[s + k] = true;
            }
        }
        for (int k = 0; k < script.size(); k++) {
            if (script.get(k).kind() != Kind.SAME) {
                assertThat(covered[k]).as("line %d, %s", k, script.get(k)).isTrue();
            }
        }
    }

    /** Up to {@code context} kept lines around the changes, and changes closer than 2c + 1 kept lines share a hunk. */
    @Property(tries = 1000)
    void contextIsAsGitGivesIt(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        var changes = new ArrayList<Integer>();
        for (int k = 0; k < script.size(); k++) {
            if (script.get(k).kind() != Kind.SAME) {
                changes.add(k);
            }
        }
        for (var h : Patch.of(script, context).hunks()) {
            int s = placement(script, h);
            int e = s + h.lines().size();
            int first = changes.stream().filter(k -> k >= s).findFirst().orElseThrow();
            int last = changes.stream().filter(k -> k < e).reduce((a, b) -> b).orElseThrow();
            int before = changes.stream().filter(k -> k < first).reduce((a, b) -> b).map(k -> k + 1).orElse(0);
            int after = changes.stream().filter(k -> k > last).findFirst().orElse(script.size());
            assertThat(first - s).as("context before %s", h).isEqualTo(Math.min(context, first - before));
            assertThat(e - 1 - last).as("context after %s", h).isEqualTo(Math.min(context, after - last - 1));
            assertThat(after - last - 1 > 2 * context || after == script.size()).as("split after %s", h).isTrue();
            for (int k = first; k < last; k++) {
                int next = k + 1;
                while (script.get(next).kind() == Kind.SAME) {
                    next++;
                }
                assertThat(next - k - 1).as("kept lines inside %s", h).isLessThanOrEqualTo(2 * context);
                k = next - 1;
            }
        }
    }

    @Property(tries = 1000)
    void applyingGivesTheNewText(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        assertThat(Patch.of(script, context).apply(Scripts.oldText(script)))
                .isEqualTo(Optional.of(Scripts.newText(script)));
    }

    @Property(tries = 1000)
    void parseReadsWhatRenderPrints(@ForAll("scripts") List<Line> script, @ForAll @IntRange(max = 4) int context,
                                    @ForAll("paths") String path) {
        var p = Patch.of(script, context);
        assertThat(Patch.parse(p.render(path))).isEqualTo(p);
    }

    @Property
    void parseReadsABinaryPatchBack(@ForAll("paths") String path) {
        var binary = new Patch(List.of(), true);
        assertThat(Patch.parse(binary.render(path))).isEqualTo(binary);
    }

    @Property
    void noneAppliesAsTheIdentity(@ForAll("texts") String text) {
        assertThat(Patch.NONE.apply(text)).isEqualTo(Optional.of(text));
    }

    @Property
    void aScriptWithoutChangesHasNoHunks(@ForAll("unchanged") List<Line> script, @ForAll @IntRange(max = 4) int context) {
        assertThat(Patch.of(script, context)).isEqualTo(Patch.NONE);
    }

    @Example
    void readsAMissingNewlineAtTheEnd() {
        var diff = """
                diff --git a/f.txt b/f.txt
                index 3f9d8a1..b4c2e55 100644
                --- a/f.txt
                +++ b/f.txt
                @@ -1,2 +1,2 @@
                 a
                -b
                \\ No newline at end of file
                +c
                \\ No newline at end of file
                """;
        var p = Patch.parse(diff);
        assertThat(p).isEqualTo(new Patch(List.of(new Hunk(1, 1, List.of(Line.same("a"),
                new Line(Kind.REMOVED, "b", false), new Line(Kind.ADDED, "c", false)))), false));
        assertThat(p.apply("a\nb")).contains("a\nc");
        assertThat(p.apply("a\nb\n")).isEmpty();
    }

    @Example
    void readsABinaryPatch() {
        var p = Patch.parse("""
                diff --git a/x b/x
                index 1234567..89abcde 100644
                Binary files a/x and b/x differ
                """);
        assertThat(p.binary()).isTrue();
        assertThat(p.hunks()).isEmpty();
        assertThatThrownBy(() -> p.apply("")).isInstanceOf(IllegalArgumentException.class);
    }

    @Example
    void readsAHunkHeaderWithoutCounts() {
        var p = Patch.parse("""
                --- a/x
                +++ b/x
                @@ -3 +3 @@ section
                -c
                +C
                """);
        assertThat(p.hunks()).containsExactly(new Hunk(3, 3, List.of(Line.removed("c"), Line.added("C"))));
        assertThat(p.apply("a\nb\nc\nd\n")).contains("a\nb\nC\nd\n");
    }

    @Example
    void readsANewFileAndAnInsertion() {
        var created = Patch.parse("@@ -0,0 +1,2 @@\n+x\n+y\n");
        assertThat(created.apply("")).contains("x\ny\n");
        var inserted = Patch.parse("@@ -1,0 +2 @@\n+between\n");
        assertThat(inserted.apply("a\nb\n")).contains("a\nbetween\nb\n");
        assertThat(Patch.parse("")).isEqualTo(Patch.NONE);
    }

    @Example
    void quotesPathsAsGitDoes() {
        assertThat(Patch.quote("a/plain name.txt")).isEqualTo("a/plain name.txt");
        assertThat(Patch.quote("a/say \"hi\"")).isEqualTo("\"a/say \\\"hi\\\"\"");
        assertThat(Patch.quote("a/é\tx")).isEqualTo("\"a/\\303\\251\\tx\"");
    }

    @Example
    void rejectsACutShortHunk() {
        assertThatThrownBy(() -> Patch.parse("@@ -1,3 +1,3 @@\n a\n")).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cut short");
    }
}
