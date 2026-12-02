package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import lotus.git.Gutter;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The marks of a text against its base: the laws of the pure function the gutter's exact pass runs. */
class ChangesLawsTest {

    @Provide
    Arbitrary<String> texts() {
        var line = Arbitraries.of("a", "b", "c", "d", "", "e f");
        return line.list().ofMaxSize(25).flatMap(lines -> Arbitraries.of(true, false)
                .map(end -> String.join("\n", lines) + (end && !lines.isEmpty() ? "\n" : "")));
    }

    private static List<String> lines(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        var all = new ArrayList<>(List.of(text.split("\n", -1)));
        if (text.endsWith("\n")) {
            all.removeLast();
        }
        return all;
    }

    @Property
    void aTextAgainstItselfHasNoMarks(@ForAll("texts") String text) {
        assertThat(Changes.marks(text, text)).isEmpty();
    }

    @Property
    void marksAreOrderedInsideTheTextWithAnUnmarkedLineBetween(@ForAll("texts") String base,
                                                               @ForAll("texts") String text) {
        var marks = Changes.marks(base, text);
        int count = lines(text).size();
        int end = -1;
        for (var m : marks) {
            assertThat(m.from()).isGreaterThan(end);
            assertThat(m.to()).isLessThanOrEqualTo(count);
            end = m.to();
        }
    }

    /** The lines no mark covers are the base's lines, in order: what a diff keeps. */
    @Property
    void unmarkedLinesAreASubsequenceOfTheBase(@ForAll("texts") String base, @ForAll("texts") String text) {
        var marked = new boolean[lines(text).size() + 1];
        for (var m : Changes.marks(base, text)) {
            for (int i = m.from(); i < m.to(); i++) {
                marked[i] = true;
            }
        }
        var kept = new ArrayList<String>();
        var all = lines(text);
        for (int i = 0; i < all.size(); i++) {
            if (!marked[i]) {
                kept.add(all.get(i));
            }
        }
        var from = lines(base);
        int at = 0;
        for (var line : kept) {
            while (at < from.size() && !from.get(at).equals(line)) {
                at++;
            }
            assertThat(at).as("unmarked line \"" + line + "\" is in the base, in order").isLessThan(from.size());
            at++;
        }
    }

    @Property
    void aTextWithOnlyNewLinesIsMarkedAdded(@ForAll("texts") String text) {
        var marks = Changes.marks("", text);
        if (lines(text).isEmpty()) {
            assertThat(marks).isEmpty();
        } else {
            assertThat(marks).containsExactly(new Gutter.Mark(0, lines(text).size(), Gutter.Kind.ADDED));
        }
    }

    @Property
    void aTextWithNoLinesLeftIsOnePointAtTheTop(@ForAll("texts") String base) {
        var marks = Changes.marks(base, "");
        if (lines(base).isEmpty()) {
            assertThat(marks).isEmpty();
        } else {
            assertThat(marks).containsExactly(new Gutter.Mark(0, 0, Gutter.Kind.REMOVED));
        }
    }

    @Example
    void changedAddedAndRemovedLines() {
        assertThat(Changes.marks("a\nb\nc\nd\ne\n", "a\nB\nc\ne\nf\n")).containsExactly(
                new Gutter.Mark(1, 2, Gutter.Kind.MODIFIED), new Gutter.Mark(3, 3, Gutter.Kind.REMOVED),
                new Gutter.Mark(4, 5, Gutter.Kind.ADDED));
    }
}
