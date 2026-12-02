package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

/** Inline assist takes whole lines around the selection, and reads the model's answer as lines to put in. */
class InlineEditLawsTest {

    /** The lines taken start a line, end one (or the text), and hold the whole selection. */
    @Property(tries = 500)
    void wholeLinesHoldTheSelection(@ForAll String text, @ForAll @IntRange(max = 200) int a,
                                    @ForAll @IntRange(max = 200) int b) {
        int start = Math.min(a, text.length());
        int end = Math.min(b, text.length());
        var r = InlineEdit.lines(text, start, end);
        assertThat(r[0]).isBetween(0, text.length());
        assertThat(r[1]).isBetween(r[0], text.length());
        assertThat(r[0] == 0 || text.charAt(r[0] - 1) == '\n').isTrue();
        assertThat(r[1] == text.length() || text.charAt(r[1] - 1) == '\n').isTrue();
        assertThat(r[0]).isLessThanOrEqualTo(Math.min(start, end));
        int lo = Math.min(start, end);
        int hi = Math.max(start, end);
        boolean endsAtLineStart = hi > lo && text.charAt(hi - 1) == '\n';
        assertThat(r[1]).isGreaterThanOrEqualTo(endsAtLineStart ? hi - 1 : hi);
    }

    @Example
    void answersAreReadAsLines() {
        assertThat(InlineEdit.clean("```java\n    int x = 2;\n```", "    int x = 1;\n")).isEqualTo("    int x = 2;\n");
        assertThat(InlineEdit.clean("\n\n    int x = 2;  \n\n", "    int x = 1;")).isEqualTo("    int x = 2;");
        assertThat(InlineEdit.lines("a\nbb\nc", 3, 3)).containsExactly(2, 5);
        assertThat(InlineEdit.lines("a\nbb\nc", 0, 2)).containsExactly(0, 2); // ends where line 2 starts: line 1 only
    }
}
