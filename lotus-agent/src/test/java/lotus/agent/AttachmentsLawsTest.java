package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Mentions read back as their paths, and pictures among them are found once each. */
class AttachmentsLawsTest {

    @Provide
    Arbitrary<String> paths() {
        var part = Arbitraries.strings().withCharRange('a', 'z').withChars('-', '_', ' ').ofMinLength(1).ofMaxLength(8)
                .filter(s -> !s.isBlank() && !s.startsWith(" ") && !s.endsWith(" "));
        return part.list().ofMinSize(1).ofMaxSize(3).flatMap(l -> Arbitraries.of(".png", ".java", ".jpeg", ".md")
                .map(ext -> String.join("/", l) + ext));
    }

    @Provide
    Arbitrary<List<String>> lists() {
        return paths().list().ofMaxSize(5);
    }

    /** What the composer writes for a path (and lines) reads back as that path. */
    @Property(tries = 400)
    void aComposerMentionReadsBack(@ForAll("paths") String path, @ForAll @IntRange(min = 1, max = 50) int from,
                                   @ForAll @IntRange(max = 5) int more, @ForAll boolean lines) {
        var written = "@" + (path.contains(" ") ? "\"" + path + "\"" : path)
                + (lines && !path.contains(" ") ? ":" + from + (more > 0 ? "-" + (from + more) : "") : "");
        assertThat(Attachments.mentions("Look at " + written + " please")).containsExactly(path);
    }

    @Property(tries = 300)
    void picturesComeOnceInOrder(@ForAll("lists") List<String> paths) {
        var request = String.join(" and ", paths.stream().map(p -> "@" + (p.contains(" ") ? "\"" + p + "\"" : p)).toList());
        var expected = paths.stream().distinct().filter(p -> Attachments.mediaType(p).isPresent()).toList();
        assertThat(Attachments.images(request)).isEqualTo(expected);
    }

    @Example
    void mentionsInProse() {
        assertThat(Attachments.mentions("Fix the layout like @mock.png, see @src/A.java:3-9. Not email@x.com"))
                .containsExactly("mock.png", "src/A.java");
        assertThat(Attachments.images("@a.PNG @b.txt @c.webp")).containsExactly("a.PNG", "c.webp");
        assertThat(Attachments.mediaType("x.jpg")).contains("image/jpeg");
    }
}
