package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** A draft's {@code @file} mentions: where they are, what they name, and taking one out again. */
class MentionsTest {

    @Example
    void aBarePathEndsAtTheFirstWhitespace() {
        var draft = "see @src/A.java and @README.md";
        assertThat(Mentions.of(draft)).extracting(Mentions.Mention::path).containsExactly("src/A.java", "README.md");
        assertThat(Mentions.of(draft)).extracting(Mentions.Mention::start).containsExactly(4, 20);
    }

    @Example
    void aPathWithSpacesIsQuoted() {
        var all = Mentions.of("@\"/tmp/my dir/Pasted 1.png\" @a/b.txt");
        assertThat(all).extracting(Mentions.Mention::path).containsExactly("/tmp/my dir/Pasted 1.png", "a/b.txt");
        assertThat(all.getFirst().end()).isEqualTo(27); // just after the closing quote
    }

    @Example
    void linesFollowThePath() {
        var all = Mentions.of("@src/A.java:3-4\n@src/B.java:7\n@src/C.java#L9");
        assertThat(all).extracting(Mentions.Mention::path).containsExactly("src/A.java", "src/B.java", "src/C.java");
        assertThat(all).extracting(Mentions.Mention::from).containsExactly(3, 7, 9);
        assertThat(all).extracting(Mentions.Mention::to).containsExactly(4, 7, 9);
        assertThat(all.getFirst().label()).isEqualTo("A.java:3-4");
    }

    @Example
    void anAtInAWordIsNoMention() {
        assertThat(Mentions.of("mail me at a@b.com")).isEmpty();
        assertThat(Mentions.of("@")).isEmpty();
        assertThat(Mentions.of("@\"unclosed")).isEmpty();
    }

    @Example
    void withoutTakesTheMentionAndItsSpaceOut() {
        var draft = "one @a.txt two @b.txt three";
        var b = Mentions.of(draft).getLast();
        assertThat(Mentions.without(draft, b)).isEqualTo("one @a.txt two three");
        var a = Mentions.of(draft).getFirst();
        assertThat(Mentions.without(draft, a)).isEqualTo("one two @b.txt three");
    }

    /** What a paste adds, as {@link Harness#mention} writes it, reads back as that file. */
    @Property
    void whatAPasteWritesReadsBack(@ForAll("names") String name) {
        var written = Harness.mention("a line", name);
        var found = Mentions.of(written);
        assertThat(found).hasSize(1);
        assertThat(found.getFirst().path()).isEqualTo(name);
        assertThat(found.getFirst().start()).isEqualTo(written.indexOf('@'));
        assertThat(found.getFirst().end()).isEqualTo(written.length() - 1);
    }

    /** Taking one mention out finds the rest where they were, moved by what went. */
    @Property
    void withoutFindsTheSameMentionsLessOne(@ForAll("drafts") String draft) {
        var all = Mentions.of(draft);
        for (int i = 0; i < all.size(); i++) {
            var left = Mentions.of(Mentions.without(draft, all.get(i)));
            var expected = new ArrayList<>(all);
            expected.remove(i);
            assertThat(left).extracting(Mentions.Mention::path).as(draft)
                    .containsExactlyElementsOf(expected.stream().map(Mentions.Mention::path).toList());
        }
    }

    /** The mentions of a draft never overlap and come in order. */
    @Property
    void mentionsAreOrderedAndApart(@ForAll("drafts") String draft) {
        var all = Mentions.of(draft);
        for (int i = 0; i < all.size(); i++) {
            var m = all.get(i);
            assertThat(m.path()).isNotEmpty();
            assertThat(m.start()).isLessThan(m.end());
            if (i > 0) {
                assertThat(m.start()).isGreaterThan(all.get(i - 1).end());
            }
        }
    }

    @Provide
    Arbitrary<String> names() {
        return Arbitraries.of("a.txt", "src/A.java", "/etc/hosts", "my dir/A b.png", "a b c/d e.txt");
    }

    @Provide
    Arbitrary<String> drafts() {
        var words = Arbitraries.of("word", "@a.txt", "@\"b c.txt\"", "@d/e.java:3-4", "@f.java#L7", "a@b", "@\"x",
                "\n", "  ", "@", "c");
        return words.list().ofMaxSize(6).map(parts -> String.join(" ", parts));
    }
}
