package lotus.agent;

import static org.assertj.core.api.Assertions.assertThat;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** When a conversation is summed up: a share per kind of model, bounded, read from the model's name alone. */
class CompactAtLawsTest {

    @Property
    void bothSharesStayInBounds(@ForAll int strong, @ForAll int other) {
        var at = new CompactAt(strong, other);
        assertThat(at.strong()).isBetween(CompactAt.MIN, CompactAt.MAX);
        assertThat(at.other()).isBetween(CompactAt.MIN, CompactAt.MAX);
    }

    @Property
    void aLightWordMakesAnyModelOrdinary(@ForAll("names") String name, @ForAll("light") String light) {
        assertThat(CompactAt.strong(name + "-" + light)).isFalse();
        assertThat(CompactAt.strong(light + "-" + name)).isFalse();
    }

    @Example
    void theFlagshipsAreStrongAndTheirSmallSiblingsAreNot() {
        assertThat(CompactAt.strong("claude-opus-5-5")).isTrue();
        assertThat(CompactAt.strong("claude-fable-5-2")).isTrue();
        assertThat(CompactAt.strong("gpt-5.1")).isTrue();
        assertThat(CompactAt.strong("openai/gpt-5-codex")).isTrue();
        assertThat(CompactAt.strong("gemini-3-pro")).isTrue();
        assertThat(CompactAt.strong("o3")).isTrue();
        assertThat(CompactAt.strong("grok-4")).isTrue();
        assertThat(CompactAt.strong("gpt-5-mini")).isFalse();
        assertThat(CompactAt.strong("claude-haiku-5-5")).isFalse();
        assertThat(CompactAt.strong("claude-sonnet-5-5")).isFalse();
        assertThat(CompactAt.strong("gemini-3-flash")).isFalse();
        assertThat(CompactAt.strong("gpt-50")).isFalse();
        assertThat(CompactAt.strong("deepseek-chat")).isFalse();
        assertThat(CompactAt.strong("")).isFalse();
    }

    @Property
    void theStrongShareIsForStrongModelsAndTheOtherForTheRest(@ForAll("names") String model,
                                                             @ForAll int strong, @ForAll int other) {
        var at = new CompactAt(strong, other);
        assertThat(at.percent(model)).isEqualTo(CompactAt.strong(model) ? at.strong() : at.other());
    }

    @Property
    void dueExactlyFromTheShareOfAKnownWindow(@ForAll("names") String model, @ForAll @IntRange(max = 100) int strong,
                                             @ForAll @IntRange(max = 100) int other,
                                             @ForAll @IntRange(max = 2_000_000) int used,
                                             @ForAll @IntRange(max = 2_000_000) int window) {
        var at = new CompactAt(strong, other);
        assertThat(at.due(used, window, model))
                .isEqualTo(window > 0 && used * 100.0 >= (double) at.percent(model) * window);
        if (at.due(used, window, model)) {
            assertThat(at.due(used + 1, window, model)).isTrue();
        }
        assertThat(at.due(used, 0, model)).isFalse();
    }

    @Provide
    Arbitrary<String> names() {
        return Arbitraries.oneOf(Arbitraries.of("claude-opus-5-5", "gpt-5.1", "gemini-3-pro", "o3", "grok-4",
                        "claude-sonnet-5-5", "deepseek-chat", "qwen3-coder", "llama-4"),
                Arbitraries.strings().withCharRange('a', 'z').withChars('-', '.', '/', '5').ofMaxLength(20));
    }

    @Provide
    Arbitrary<String> light() {
        return Arbitraries.of(CompactAt.LIGHT);
    }
}
