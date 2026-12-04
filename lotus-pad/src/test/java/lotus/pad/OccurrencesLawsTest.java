package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import lotus.api.TextRange;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Laws of the places a selection's text stands elsewhere. */
class OccurrencesLawsTest {

    @Provide
    Arbitrary<String> texts() {
        return Arbitraries.strings().withChars("ab _\n.").ofMaxLength(60);
    }

    @Property
    void everyPlaceHoldsTheSelectedTextAndNoneMeetsTheSelection(@ForAll("texts") String text,
            @ForAll @IntRange(max = 60) int a, @ForAll @IntRange(max = 8) int n) {
        int start = Math.min(a, text.length());
        int end = Math.min(start + n, text.length());
        var found = Occurrences.of(text, start, end);
        var needle = text.substring(start, end);
        for (var r : found) {
            assertThat(text.substring(r.start(), r.end())).isEqualTo(needle);
            assertThat(r.end() <= start || r.start() >= end).isTrue();
        }
    }

    @Property
    void placesAreInOrderAndApart(@ForAll("texts") String text, @ForAll @IntRange(max = 60) int a,
            @ForAll @IntRange(max = 8) int n) {
        int start = Math.min(a, text.length());
        var found = Occurrences.of(text, start, Math.min(start + n, text.length()));
        for (int i = 1; i < found.size(); i++) {
            assertThat(found.get(i).start()).isGreaterThanOrEqualTo(found.get(i - 1).end());
        }
    }

    @Property
    void aWordFindsOnlyWholeWords(@ForAll("texts") String text, @ForAll @IntRange(max = 60) int a,
            @ForAll @IntRange(max = 8) int n) {
        int start = Math.min(a, text.length());
        int end = Math.min(start + n, text.length());
        var needle = text.substring(start, end);
        if (needle.isEmpty() || !needle.chars().allMatch(c -> c == 'a' || c == 'b' || c == '_')) {
            return;
        }
        for (var r : Occurrences.of(text, start, end)) {
            assertThat(r.start() == 0 || " \n.".indexOf(text.charAt(r.start() - 1)) >= 0).isTrue();
            assertThat(r.end() == text.length() || " \n.".indexOf(text.charAt(r.end())) >= 0).isTrue();
        }
    }

    @Property
    void nothingIsMarkedForAnEmptyBlankOrManyLineSelection(@ForAll("texts") String text,
            @ForAll @IntRange(max = 60) int a, @ForAll @IntRange(max = 8) int n) {
        int start = Math.min(a, text.length());
        int end = Math.min(start + n, text.length());
        var needle = text.substring(start, end);
        if (needle.isBlank() || needle.contains("\n")) {
            assertThat(Occurrences.of(text, start, end)).isEmpty();
        }
    }

    @Example
    void aSelectedNameMarksItsOtherUses() {
        var text = "var map = new HashMap<>();\nmap.put(1, 2);\nreturn map;\nmapped();\n";
        int at = text.indexOf("map");
        assertThat(Occurrences.of(text, at, at + 3)).containsExactly(new TextRange(27, 30), new TextRange(49, 52));
        int part = text.indexOf("Map");
        assertThat(Occurrences.of(text, part, part + 3)).isEmpty(); // part of a word: case counts
        assertThat(Occurrences.cached(text, at, at + 3)).isEqualTo(Occurrences.of(text, at, at + 3));
    }

    @Example
    void textThatIsNotAWordIsFoundAnywhere() {
        var text = "a.b a.bc";
        assertThat(Occurrences.of(text, 0, 3)).isEqualTo(List.of(new TextRange(4, 7)));
    }
}
