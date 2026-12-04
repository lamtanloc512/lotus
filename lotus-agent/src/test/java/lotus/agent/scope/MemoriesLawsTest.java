package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** The names memories are kept under, and which message goes to the model. */
class MemoriesLawsTest {

    @Provide
    Arbitrary<String> keys() {
        return Arbitraries.strings().withChars("abcs0123456789-#._ é/").ofMinLength(1).ofMaxLength(24);
    }

    @Property
    void everyGenerationOfAKeyBelongsToIt(@ForAll("keys") String key, @ForAll @IntRange(max = 100_000) int g) {
        assertThat(Memories.belongs(Memories.name(key, g), key)).isTrue();
    }

    @Property
    void generationsHaveDifferentNames(@ForAll("keys") String key, @ForAll @IntRange(max = 1000) int a,
                                       @ForAll @IntRange(max = 1000) int b) {
        assertThat(Memories.name(key, a).equals(Memories.name(key, b))).isEqualTo(a == b);
    }

    @Property
    void theFirstGenerationIsTheKeyItself(@ForAll("keys") String key) {
        assertThat(Memories.name(key, 0)).isEqualTo(key);
    }

    /** Another key's names never belong to a key unless they extend it with a generation. */
    @Property
    void aNameBelongsOnlyToItsKey(@ForAll("keys") String key, @ForAll("keys") String other,
                                  @ForAll @IntRange(max = 1000) int g) {
        var name = Memories.name(other, g);
        if (Memories.belongs(name, key)) {
            assertThat(name.equals(key) || name.startsWith(key + "#")).isTrue();
        }
    }

    @Property
    void aGenerationReadsBack(@ForAll @IntRange(max = 999_999_999) int g) {
        assertThat(Memories.parse(Integer.toString(g))).contains(g);
    }

    @Property
    void anythingElseIsNoGeneration(@ForAll String text) {
        Memories.parse(text).ifPresent(g -> assertThat(Integer.toString(g)).isEqualTo(text.strip()));
    }

    /** The file of a key: one per key, and a plain name a folder can hold. */
    @Property
    void keysHaveTheirOwnFiles(@ForAll("keys") String a, @ForAll("keys") String b) {
        assertThat(Memories.file(a).equals(Memories.file(b))).isEqualTo(a.equals(b));
        assertThat(Memories.file(a)).matches("[A-Za-z0-9._-]+").doesNotStartWith(".");
    }

    /** What remembers a conversation is sent the request alone; anything else the replay, when there is one. */
    @Property
    void theReplayGoesOnlyWhereTheConversationIsNotRemembered(@ForAll boolean remembers, @ForAll String request,
                                                              @ForAll Optional<String> replay) {
        var sent = Memories.message(remembers, request, replay);
        assertThat(sent).isEqualTo(remembers || replay.isEmpty() ? request : replay.get());
    }
}
