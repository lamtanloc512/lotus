package lotus.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.FontWeight;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.constraints.CharRange;

/** The wrapping contract, checked on the monospace measurer. */
class TextMeasurerTest {

    private static final TextMeasurer TEXT = TextMeasurer.monospace();

    private static String sentence(List<String> words) {
        return String.join(" ", words);
    }

    @Property
    void neverWiderThanTheLimitUnlessAWordIs(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int maxWidth) {
        var size = TEXT.measure(sentence(words), TextSpec.of(14), maxWidth);
        float widestWord = 0;
        for (var w : words) {
            widestWord = Math.max(widestWord, (float) Math.ceil(w.length() * 7));
        }
        assertThat(size.width()).isLessThanOrEqualTo(Math.max(maxWidth, widestWord));
    }

    @Property
    void heightIsLinesTimesLineHeight(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int maxWidth) {
        var size = TEXT.measure(sentence(words), new TextSpec(14, FontWeight.REGULAR, 1.5f, 0, 0), maxWidth);
        float lines = size.height() / 21f;
        assertThat(lines).isEqualTo((float) Math.round(lines)).isGreaterThanOrEqualTo(1f);
    }

    @Property
    void maxLinesCapsTheHeightAndTheWidth(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int maxWidth, @ForAll @IntRange(min = 1, max = 3) int maxLines) {
        var size = TEXT.measure(sentence(words), new TextSpec(14, FontWeight.REGULAR, 0, 0, maxLines), maxWidth);
        assertThat(size.height()).isLessThanOrEqualTo(maxLines * 17.5f);
        assertThat(size.width()).isLessThanOrEqualTo(maxWidth);
    }

    @Property
    void moreRoomNeverMeansMoreLines(
            @ForAll @Size(max = 12) List<@StringLength(min = 1, max = 10) @CharRange(from = 'a', to = 'z') String> words,
            @ForAll @IntRange(min = 0, max = 300) int narrow, @ForAll @IntRange(min = 0, max = 300) int extra) {
        var spec = TextSpec.of(14);
        assertThat(TEXT.measure(sentence(words), spec, narrow + extra).height())
                .isLessThanOrEqualTo(TEXT.measure(sentence(words), spec, narrow).height());
    }

    @Example
    void wrapsBetweenWords() {
        // "hello world again" at 7 px per character: 17 chars = 119 px; 80 px fits "hello world" (77)
        var spec = TextSpec.of(14);
        assertThat(TEXT.measure("hello world again", spec, Float.POSITIVE_INFINITY)).isEqualTo(new lotus.core.Size(119, 17.5f));
        assertThat(TEXT.measure("hello world again", spec, 80)).isEqualTo(new lotus.core.Size(77, 35));
        assertThat(TEXT.measure("hello world again", spec, 40)).isEqualTo(new lotus.core.Size(35, 52.5f));
        assertThat(TEXT.measure("", spec, 40)).isEqualTo(new lotus.core.Size(0, 17.5f));
    }

    @Example
    void letterSpacingWidensEveryCharacter() {
        var spaced = new TextSpec(14, FontWeight.REGULAR, 0, 1, 0);
        assertThat(TEXT.measure("abcd", spaced, Float.POSITIVE_INFINITY).width()).isEqualTo(32f);
    }
}
