package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Copy and Trim: the laws of {@link CopyTrim}. */
class CopyTrimLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars('a', 'b', ' ', '\t', '\n').ofMaxLength(60);
    }

    @Provide
    Arbitrary<String> unindentedTexts() {
        var line = Arbitraries.strings().withChars('a', 'b', ' ').ofMaxLength(8).map(s -> "x" + s.stripTrailing());
        return line.list().ofMaxSize(6).map(l -> String.join("\n", l));
    }

    private static boolean blank(String line) {
        return line.isBlank();
    }

    @Property
    void noLineEndsInWhiteSpace(@ForAll("texts") String text) {
        for (var line : CopyTrim.of(text).split("\n", -1)) {
            assertThat(line.stripTrailing()).isEqualTo(line);
        }
    }

    @Property
    void whenThereIsAnythingToCopyOneLineStartsInColumnZero(@ForAll("texts") String text) {
        var lines = CopyTrim.of(text).split("\n", -1);
        if (Arrays.stream(lines).anyMatch(l -> !blank(l))) {
            assertThat(Arrays.stream(lines).filter(l -> !blank(l))).anyMatch(l -> !Character.isWhitespace(l.charAt(0)));
        }
    }

    @Property
    void theLinesKeepTheirIndentationRelativeToEachOtherAndTheirText(@ForAll("texts") String text) {
        var before = text.split("\n", -1);
        var after = CopyTrim.of(text).split("\n", -1);
        assertThat(after).hasSameSizeAs(before);
        int shift = -1;
        for (int i = 0; i < before.length; i++) {
            if (blank(before[i])) {
                assertThat(after[i]).isEmpty();
                continue;
            }
            assertThat(after[i].strip()).isEqualTo(before[i].strip());
            int removed = CopyTrim.indentation(before[i]) - CopyTrim.indentation(after[i]);
            assertThat(removed).isGreaterThanOrEqualTo(0);
            assertThat(shift < 0 || shift == removed).as("the same indentation off every line").isTrue();
            shift = removed;
        }
    }

    @Property
    void textWithNoIndentationAndNoTrailingWhiteSpaceIsUnchanged(@ForAll("unindentedTexts") String text) {
        assertThat(CopyTrim.of(text)).isEqualTo(text);
    }

    @Property
    void trimmingTwiceChangesNothing(@ForAll("texts") String text) {
        var once = CopyTrim.of(text);
        assertThat(CopyTrim.of(once)).isEqualTo(once);
    }

    @Example
    void aBlockComesOutOfItsNesting() {
        assertThat(CopyTrim.of("    if x:  \n        y()\t\n\n    z()")).isEqualTo("if x:\n    y()\n\nz()");
    }

    @Example
    void windowsLineBreaksStayAndBlankLinesLoseTheirWhiteSpace() {
        assertThat(CopyTrim.of("  a \r\n   \r\n    b\r\n")).isEqualTo("a\r\n\r\n  b\r\n");
        assertThat(CopyTrim.of("")).isEmpty();
        assertThat(CopyTrim.of("   \n  ")).isEqualTo("\n");
    }
}
