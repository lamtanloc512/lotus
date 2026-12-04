package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Chars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.StringLength;

/** Laws of {@link Cut}: what goes into a prompt or a tool's result within a budget. */
class CutLawsTest {

    @Property
    void aTextWithinTheBudgetIsKeptWhole(@ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 200) String text,
                                         @ForAll @IntRange(min = 1, max = 400) int max) {
        var cut = Cut.of(text, max);
        if (text.length() <= max) {
            assertThat(cut.kept()).isEqualTo(text);
            assertThat(cut.whole()).isTrue();
        }
    }

    @Property
    void whatIsKeptIsAPrefixWithinTheBudget(@ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 400) String text,
                                            @ForAll @IntRange(min = 1, max = 400) int max) {
        var cut = Cut.of(text, max);
        assertThat(text).startsWith(cut.kept());
        assertThat(cut.kept().length()).isLessThanOrEqualTo(max);
    }

    @Property
    void aCutEndsAfterALineUnlessTheFirstLineIsTooLong(
            @ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 400) String text,
            @ForAll @IntRange(min = 1, max = 400) int max) {
        var cut = Cut.of(text, max);
        if (!cut.whole()) {
            int firstBreak = text.indexOf('\n');
            if (firstBreak >= 0 && firstBreak < max) {
                assertThat(cut.kept()).endsWith("\n");
            }
        }
    }

    @Property
    void theLinesKeptAreTheBreaksInWhatIsKept(@ForAll @Chars({'a', 'b', '\n'}) @StringLength(max = 400) String text,
                                              @ForAll @IntRange(min = 1, max = 400) int max) {
        var cut = Cut.of(text, max);
        if (!cut.whole()) {
            assertThat(cut.lines()).isEqualTo((int) cut.kept().chars().filter(c -> c == '\n').count());
            assertThat(cut.lines()).isLessThan(cut.total());
        }
    }
}
