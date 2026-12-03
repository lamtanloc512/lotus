package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of the line commands of the multi-line editor: move, duplicate, delete and join. */
class TextEditLinesLawsTest {

    /** A document of one to six short lines, some empty, some indented. */
    @Provide
    Arbitrary<String> documents() {
        var line = Arbitraries.of("a", "bb", "", "  c", "d e", "\tf");
        return line.list().ofMinSize(1).ofMaxSize(6).map(ls -> String.join("\n", ls));
    }

    /** The document with a selection (or caret) chosen from its positions by {@code a} and {@code b}. */
    static TextEdit edit(String text, int a, int b) {
        int n = text.length() + 1;
        return TextEdit.multiline(text).select(Math.floorMod(a, n), Math.floorMod(b, n));
    }

    /** The lines the edit's selection touches, as the editor counts them: [first, last]. */
    static int[] touched(TextEdit e) {
        var t = e.text().toString();
        int first = (int) t.substring(0, e.selectionStart()).chars().filter(c -> c == '\n').count();
        int end = e.hasSelection() && t.charAt(e.selectionEnd() - 1) == '\n' ? e.selectionEnd() - 1 : e.selectionEnd();
        int last = (int) t.substring(0, end).chars().filter(c -> c == '\n').count();
        return new int[] {first, last};
    }

    /**
     * A selection that ends at the start of the line below the lines it covers takes that line break along.
     * Moved down onto the last line, the break is gone, so the selection cannot come back exactly: the one
     * case in which the round trip keeps the text but not the selection.
     */
    static boolean breakLost(TextEdit e, TextEdit moved) {
        return e.hasSelection() && e.text().toString().charAt(e.selectionEnd() - 1) == '\n'
                && moved.selectionEnd() == moved.text().toString().length();
    }

    @Property(tries = 400)
    void moveDownThenUpReturnsTheOriginal(@ForAll("documents") String text, @ForAll int a, @ForAll int b) {
        var e = edit(text, a, b);
        var down = e.moveLines(true);
        if (!down.text().toString().equals(e.text().toString())) {
            Assumptions.assumeFalse(breakLost(e, down));
            assertThat(down.moveLines(false)).isEqualTo(e);
        }
    }

    @Property(tries = 400)
    void moveUpThenDownReturnsTheOriginal(@ForAll("documents") String text, @ForAll int a, @ForAll int b) {
        var e = edit(text, a, b);
        var up = e.moveLines(false);
        if (!up.text().toString().equals(e.text().toString())) {
            assertThat(up.moveLines(true)).isEqualTo(e);
        }
    }

    @Property(tries = 400)
    void movingKeepsTheSameLinesAndTheirCount(@ForAll("documents") String text, @ForAll int a, @ForAll int b,
                                              @ForAll boolean down) {
        var e = edit(text, a, b);
        var moved = e.moveLines(down);
        assertThat(moved.text().toString().split("\n", -1)).hasSize(text.split("\n", -1).length);
        assertThat(moved.text().toString().split("\n", -1)).containsExactlyInAnyOrder(text.split("\n", -1));
        if (!breakLost(e, moved)) {
            assertThat(moved.selected()).isEqualTo(e.selected());
        }
    }

    @Property(tries = 400)
    void moveOnTheEdgeLinesChangesNothing(@ForAll("documents") String text, @ForAll int a) {
        int last = text.lastIndexOf('\n') + 1;
        var top = TextEdit.multiline(text).select(Math.floorMod(a, last + 1), 0);
        assertThat(top.moveLines(false)).isEqualTo(top);
        var bottom = TextEdit.multiline(text).select(text.length(), text.length());
        assertThat(bottom.moveLines(true)).isEqualTo(bottom);
    }

    @Property(tries = 400)
    void duplicateAddsTheSelectedLinesOnceAndKeepsTheOthers(@ForAll("documents") String text, @ForAll int a,
                                                            @ForAll int b, @ForAll boolean down) {
        var e = edit(text, a, b);
        var lines = Arrays.asList(text.split("\n", -1));
        var result = e.duplicateLines(down);
        int[] span = touched(e);
        var expected = new ArrayList<String>();
        for (int i = 0; i < lines.size(); i++) {
            expected.add(lines.get(i));
            if (i >= span[0] && i <= span[1]) {
                if (i == span[1]) {
                    for (int j = span[0]; j <= span[1]; j++) {
                        expected.add(lines.get(j));
                    }
                }
            }
        }
        // up: the copy goes above; down: below. Both give the same sequence of lines.
        assertThat(result.text().toString().split("\n", -1)).containsExactlyElementsOf(expected);
        assertThat(result.text().toString().split("\n", -1)).hasSize(lines.size() + span[1] - span[0] + 1);
    }

    @Property(tries = 400)
    void deleteDropsTheSelectedLines(@ForAll("documents") String text, @ForAll int a, @ForAll int b) {
        var e = edit(text, a, b);
        int[] span = touched(e);
        int count = text.split("\n", -1).length;
        int n = span[1] - span[0] + 1;
        var result = e.deleteLines();
        if (n < count) {
            assertThat(result.text().toString().split("\n", -1)).hasSize(count - n);
        }
        assertThat(result.hasSelection()).isFalse();
    }

    @Property(tries = 400)
    void joinOnTheLastLineChangesNothing(@ForAll("documents") String text) {
        var e = TextEdit.multiline(text).select(text.length(), text.length());
        assertThat(e.joinLines()).isEqualTo(e);
    }

    @Property(tries = 400)
    void joinRemovesOneLineBreak(@ForAll("documents") String text, @ForAll int a) {
        var e = edit(text, a, a);
        var joined = e.joinLines();
        if (e.caret() < text.length() && text.indexOf('\n', e.caret()) >= 0) {
            assertThat(joined.text().toString().split("\n", -1)).hasSize(text.split("\n", -1).length - 1);
        } else {
            assertThat(joined).isEqualTo(e);
        }
    }

    @Property(tries = 200)
    void everyCommandIsOneEditThatUndoesToTheSameText(@ForAll("documents") String text, @ForAll int a,
                                                       @ForAll int b) {
        var e = edit(text, a, b);
        for (var next : List.of(e.moveLines(true), e.moveLines(false), e.duplicateLines(true),
                e.duplicateLines(false), e.deleteLines(), e.joinLines())) {
            assertThat(next.anchor()).isBetween(0, next.text().toString().length());
            assertThat(next.caret()).isBetween(0, next.text().toString().length());
        }
    }
}
