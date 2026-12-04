package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.Chars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.jqwik.api.constraints.StringLength;

/** Laws of {@link Captured}: a command's output in bounded memory. */
class CapturedLawsTest {

    private static Captured written(List<String> chunks, int head, int tail) {
        var c = new Captured(head, tail);
        for (var chunk : chunks) {
            var bytes = chunk.getBytes(StandardCharsets.UTF_8);
            if (bytes.length == 1) {
                c.write(bytes[0]);
            } else {
                c.write(bytes, 0, bytes.length);
            }
        }
        return c;
    }

    @Property
    void everyByteIsCounted(@ForAll @Size(max = 20) List<@Chars({'a', 'b', '\n'}) @StringLength(max = 50) String> chunks,
                            @ForAll @IntRange(min = 1, max = 40) int head, @ForAll @IntRange(min = 1, max = 40) int tail) {
        assertThat(written(chunks, head, tail).size()).isEqualTo(String.join("", chunks).length());
    }

    @Property
    void whatFitsIsKeptWhole(@ForAll @Size(max = 20) List<@Chars({'a', 'b', '\n'}) @StringLength(max = 50) String> chunks,
                             @ForAll @IntRange(min = 1, max = 400) int head, @ForAll @IntRange(min = 1, max = 400) int tail) {
        var all = String.join("", chunks);
        if (all.length() <= head + tail) {
            assertThat(written(chunks, head, tail).text()).isEqualTo(all);
        }
    }

    @Property
    void pastTheBoundItKeepsTheHeadAndTheTail(
            @ForAll @Size(max = 20) List<@Chars({'a', 'b', '\n'}) @StringLength(max = 50) String> chunks,
            @ForAll @IntRange(min = 1, max = 40) int head, @ForAll @IntRange(min = 1, max = 40) int tail) {
        var all = String.join("", chunks);
        if (all.length() > head + tail) {
            var text = written(chunks, head, tail).text();
            assertThat(text).startsWith(all.substring(0, head));
            assertThat(text).endsWith(all.substring(all.length() - tail));
            assertThat(text).contains("(" + (all.length() - head - tail) + " bytes cut)");
        }
    }
}
