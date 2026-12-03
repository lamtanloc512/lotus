package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.FontWeight;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.CharRange;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/** Laws of {@link TextMeasurer#lineStarts}: the lines it names are the lines {@link TextMeasurer#measure} counts. */
class LineStartsLawsTest {

    private static final TextMeasurer MONO = TextMeasurer.monospace();
    private static final TextSpec SPEC = new TextSpec(14, FontWeight.REGULAR, 1.5f, 0, 0);

    /** A measurer that wraps only through the interface's default {@code lineStarts}. */
    private static final TextMeasurer PLAIN = MONO::measure;

    /** Law: the monospace measurer names as many lines as it measures, from 0 up, each after a space. */
    @Property
    void asManyLinesAsMeasured(
            @ForAll @Size(max = 12) List<@StringLength(max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int maxWidth) {
        var text = String.join(" ", words);
        var starts = MONO.lineStarts(text, SPEC, maxWidth);
        float lineHeight = 14 * 1.5f;
        assertThat(starts.size()).isEqualTo(Math.round(MONO.measure(text, SPEC, maxWidth).height() / lineHeight));
        assertThat(starts.getFirst()).isZero();
        for (int i = 1; i < starts.size(); i++) {
            assertThat(starts.get(i)).isGreaterThan(starts.get(i - 1));
            assertThat(text.charAt(starts.get(i) - 1)).isEqualTo(' ');
        }
    }

    /** Law: the default greedy wrap breaks words one space apart where the monospace measurer does. */
    @Property
    void theDefaultBreaksAsTheMonospaceMeasurer(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int maxWidth) {
        var text = String.join(" ", words);
        assertThat(PLAIN.lineStarts(text, SPEC, maxWidth)).isEqualTo(MONO.lineStarts(text, SPEC, maxWidth));
    }

    @Example
    void maxLinesCutsTheLines() {
        var spec = new TextSpec(14, FontWeight.REGULAR, 0, 0, 2);
        assertThat(MONO.lineStarts("aaaa bbbb cccc dddd", spec, 35)).containsExactly(0, 5);
        assertThat(MONO.lineStarts("aaaa bbbb cccc dddd", TextSpec.of(14), 35)).containsExactly(0, 5, 10, 15);
    }
}
