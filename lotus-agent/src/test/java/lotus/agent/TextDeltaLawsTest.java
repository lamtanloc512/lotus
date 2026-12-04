package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A text kept as the line edits from another: it comes back exactly, and a patch that does not fit is no text. */
class TextDeltaLawsTest {

    @Provide
    Arbitrary<List<String>> lines() {
        var line = Arbitraries.oneOf(Arbitraries.of("", " ", "\r", "x\r", "same", "\t\\u0041", "日本"),
                Arbitraries.strings().withChars("ab\r ").ofMaxLength(6));
        return line.list().ofMaxSize(60);
    }

    /** {@code text} with some of its lines dropped, changed or added, as a file's next version is. */
    private static String edited(List<String> lines, long seed) {
        var out = new ArrayList<String>();
        var r = new java.util.Random(seed);
        for (var l : lines) {
            switch (r.nextInt(8)) {
                case 0 -> { }
                case 1 -> out.add(l + "!");
                case 2 -> {
                    out.add("new " + r.nextInt(9));
                    out.add(l);
                }
                default -> out.add(l);
            }
        }
        return String.join("\n", out) + (r.nextBoolean() ? "\n" : "");
    }

    @Property(tries = 1000)
    void aPatchGivesTheTextBack(@ForAll("lines") List<String> lines, @ForAll long seed, @ForAll boolean breakAtEnd) {
        var base = String.join("\n", lines) + (breakAtEnd ? "\n" : "");
        var text = edited(lines, seed);
        var patch = TextDelta.patch(base, text);
        if (patch != null) {
            assertThat(TextDelta.apply(base, patch)).isEqualTo(text);
            assertThat(patch.length()).isLessThan(Math.max(text.length(), 64));
        }
    }

    @Property(tries = 500)
    void aTextAgainstItselfIsOneKeep(@ForAll("lines") List<String> lines) {
        var text = String.join("\n", lines);
        var patch = TextDelta.patch(text, text);
        assertThat(patch).satisfiesAnyOf(p -> assertThat(p).isNull(),
                p -> assertThat(p).isEqualTo("=" + text.split("\n", -1).length));
    }

    @Property(tries = 1000)
    void applyNeverThrows(@ForAll("lines") List<String> base, @ForAll("lines") List<String> junk) {
        var b = String.join("\n", base);
        var p = String.join("\n", junk);
        var out = TextDelta.apply(b, p);
        assertThat(out == null || out instanceof String).isTrue();
        assertThat(TextDelta.apply(b, "=999999")).isNull();
        assertThat(TextDelta.apply(b, "+3\nx")).isNull();
        assertThat(TextDelta.apply(b, "-0")).isNull();
    }
}
