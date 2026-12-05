package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The mention typed at the composer's caret ({@link Mentions#typing}) and finishing it ({@link Mentions#take}). */
class MentionTypingLawsTest {

    /** A draft around a mention: what is before it ends with a whitespace, what is after starts with one. */
    record Around(String before, String after) {
    }

    @Provide
    Arbitrary<Around> around() {
        var text = Arbitraries.strings().withChars("ab .@\n").ofMaxLength(12);
        var space = Arbitraries.of(" ", "\n");
        return Combinators.combine(text, space, text, space).as((b, s, a, t) ->
                new Around(b.isEmpty() ? b : b + s, a.isEmpty() ? a : t + a));
    }

    /** What follows an {@code @} being typed: no whitespace, no quote first. */
    @Provide
    Arbitrary<String> words() {
        return Arbitraries.strings().withChars("abcAB./_-@1").ofMinLength(0).ofMaxLength(14);
    }

    /** A path in the project: may hold spaces, never a quote, a line break or what names lines. */
    @Provide
    Arbitrary<String> paths() {
        return Arbitraries.strings().withChars("abcXY01_.-/ ").ofMinLength(1).ofMaxLength(20);
    }

    /** Any draft and caret, from characters that make mentions, quotes and lines. */
    @Provide
    Arbitrary<String> drafts() {
        return Arbitraries.strings().withChars("a@\" \n/").ofMaxLength(16);
    }

    @Property
    void theWordAtTheCaretIsWhatIsAsked(@ForAll("around") Around around, @ForAll("words") String word,
                                        @ForAll @IntRange(min = 0, max = 14) int typed) {
        int k = Math.min(typed, word.length());
        var draft = around.before() + "@" + word + around.after();
        int caret = around.before().length() + 1 + k;
        var typing = Mentions.typing(draft, caret);
        assertThat(typing).isPresent();
        assertThat(typing.get().start()).isEqualTo(around.before().length());
        assertThat(typing.get().query()).isEqualTo(word.substring(0, k));
        assertThat(typing.get().end()).isEqualTo(around.before().length() + 1 + word.length());
    }

    /** Unquoted, what is typed never holds a whitespace; quoted, never a quote or a line break. */
    @Property
    void whatIsTypedStartsAtAnAtAndHoldsNoWhitespaceUnlessQuoted(@ForAll("drafts") String draft,
                                                                 @ForAll @IntRange(min = 0, max = 16) int at) {
        int caret = Math.min(at, draft.length());
        var typing = Mentions.typing(draft, caret);
        if (typing.isEmpty()) {
            return;
        }
        var t = typing.get();
        assertThat(draft.charAt(t.start())).isEqualTo('@');
        assertThat(t.start() == 0 || Character.isWhitespace(draft.charAt(t.start() - 1))).isTrue();
        assertThat(t.start()).isLessThan(caret);
        assertThat(t.end()).isGreaterThanOrEqualTo(caret);
        if (t.quoted()) {
            assertThat(t.query()).doesNotContain("\"").doesNotContain("\n");
            assertThat(draft.substring(t.start() + 2, caret)).isEqualTo(t.query());
        } else {
            assertThat(t.query().chars().noneMatch(Character::isWhitespace)).isTrue();
            assertThat(draft.substring(t.start() + 1, caret)).isEqualTo(t.query());
        }
    }

    @Property
    void aTokenWithWhitespaceBeforeTheCaretIsNoMention(@ForAll("around") Around around, @ForAll("words") String first,
                                                       @ForAll("words") String second) {
        var tail = second.replace("@", "");
        var draft = around.before() + "@" + first + " " + tail;
        assertThat(Mentions.typing(draft, draft.length())).isEmpty();
    }

    /** Taking a file leaves a mention of exactly it, nothing typed at the caret, and the draft around it as it was. */
    @Property
    void takingAFileLeavesAMentionOfIt(@ForAll("around") Around around, @ForAll("words") String word,
                                       @ForAll("paths") String path) {
        var draft = around.before() + "@" + word + around.after();
        var typing = Mentions.typing(draft, around.before().length() + 1 + word.length()).orElseThrow();
        var taken = Mentions.take(draft, typing, path, false);
        assertThat(taken.text()).startsWith(around.before()).endsWith(around.after());
        assertThat(Mentions.of(taken.text())).anySatisfy(m -> {
            assertThat(m.start()).isEqualTo(typing.start());
            assertThat(m.path()).isEqualTo(path);
            assertThat(m.from()).isZero();
        });
        assertThat(taken.caret()).isLessThanOrEqualTo(taken.text().length());
        assertThat(Character.isWhitespace(taken.text().charAt(taken.caret() - 1))).isTrue();
        assertThat(Mentions.typing(taken.text(), taken.caret())).isEmpty();
    }

    /** Taking a folder leaves it typed, so what is in it is asked next. */
    @Property
    void takingAFolderAsksWhatIsInIt(@ForAll("around") Around around, @ForAll("words") String word,
                                     @ForAll("paths") String path) {
        var folder = path.endsWith("/") ? path.substring(0, path.length() - 1) + "x" : path;
        var draft = around.before() + "@" + word + around.after();
        var typing = Mentions.typing(draft, around.before().length() + 1 + word.length()).orElseThrow();
        var taken = Mentions.take(draft, typing, folder, true);
        assertThat(taken.text()).startsWith(around.before()).endsWith(around.after());
        var next = Mentions.typing(taken.text(), taken.caret());
        assertThat(next).isPresent();
        assertThat(next.get().start()).isEqualTo(typing.start());
        assertThat(next.get().query()).isEqualTo(folder + "/");
    }

    @Example
    void aQuotedMentionMayHoldSpaces() {
        var draft = "see @\"my dir/A b";
        var typing = Mentions.typing(draft, draft.length()).orElseThrow();
        assertThat(typing.quoted()).isTrue();
        assertThat(typing.query()).isEqualTo("my dir/A b");
        var taken = Mentions.take(draft, typing, "my dir/A b.java", false);
        assertThat(taken.text()).isEqualTo("see @\"my dir/A b.java\" ");
        assertThat(Mentions.typing(taken.text(), taken.caret())).isEmpty();
    }

    @Example
    void theCaretInsideAWordReplacesTheWholeWord() {
        var draft = "fix @Gre.java now";
        var typing = Mentions.typing(draft, 8).orElseThrow();
        assertThat(typing.query()).isEqualTo("Gre");
        assertThat(Mentions.take(draft, typing, "src/Greeting.java", false))
                .isEqualTo(new Mentions.Taken("fix @src/Greeting.java now", 23));
    }

    @Example
    void noMentionInAWordOrPastAClosingQuote() {
        assertThat(Mentions.typing("mail a@b", 8)).isEmpty();
        assertThat(Mentions.typing("@\"a b\"", 6)).isEmpty();
        assertThat(Mentions.typing("@a ", 3)).isEmpty();
        assertThat(Mentions.typing("@", 0)).isEmpty();
        assertThat(Mentions.typing("@", 1)).hasValue(new Mentions.Typing(0, 1, "", false));
    }
}
