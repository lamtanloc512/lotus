package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Locale;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.StringLength;

/** Laws of what Go to File marks in a file's name. */
class QuickOpenLawsTest {

    @Property
    void marksAreSortedApartInsideTheNameAndSpellTheQuery(@ForAll @AlphaChars @StringLength(min = 1, max = 12) String name,
                                                          @ForAll @AlphaChars @StringLength(min = 1, max = 4) String query) {
        var spans = QuickOpen.marks(name, query);
        int at = -1;
        var spelled = new StringBuilder();
        for (var s : spans) {
            assertThat(s.from()).isGreaterThan(at).isLessThan(s.to());
            assertThat(s.to()).isLessThanOrEqualTo(name.length());
            spelled.append(name, s.from(), s.to());
            at = s.to();
        }
        if (!spans.isEmpty()) {
            assertThat(spelled.toString().toLowerCase(Locale.ROOT)).isEqualTo(query.toLowerCase(Locale.ROOT));
        }
        assertThat(spans.isEmpty()).isEqualTo(Search.tier(name.toLowerCase(Locale.ROOT), query.toLowerCase(Locale.ROOT)) < 0);
    }

    @Example
    void aWholeMatchIsOneSpan() {
        assertThat(QuickOpen.marks("PadView.java", "view")).containsExactly(new ModelMenu.Span(3, 7));
        assertThat(QuickOpen.marks("PadView.java", "pvj")).containsExactly(new ModelMenu.Span(0, 1),
                new ModelMenu.Span(3, 4), new ModelMenu.Span(8, 9));
        assertThat(QuickOpen.marks("pom.xml", "")).isEmpty();
    }
}
