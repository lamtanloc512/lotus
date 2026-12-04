package lotus.agent;

import java.util.List;
import java.util.Locale;

/**
 * How full a model's context may get before the conversation is summed up (value): a share for the strong models
 * and one for the others, in whole percent. A strong model reads a long context well but each step of it costs
 * most, so it is summed up early; the others keep their whole conversation longer.
 *
 * <p>Laws: both shares lie in {@code [MIN, MAX]}; a model is strong or not by its name alone; a conversation is due
 * exactly when it holds at least the model's share of a known window.
 *
 * @param strong the share for a strong model
 * @param other  the share for any other
 */
public record CompactAt(int strong, int other) {

    /** The least share either may be. */
    public static final int MIN = 10;
    /** The most share either may be: some room must stay for the summary and the next step. */
    public static final int MAX = 95;
    /** A strong model at 40%, the others at 80%. */
    public static final CompactAt DEFAULT = new CompactAt(40, 80);

    /** Words in a model's name that make it strong. */
    static final List<String> STRONG = List.of("opus", "fable", "o1", "o3", "pro", "ultra");
    /** Families whose every model is strong, unless a word makes it light. */
    static final List<String> FAMILIES = List.of("gpt-5", "grok-4");
    /** Words that make a model light, whatever else its name says. */
    static final List<String> LIGHT = List.of("mini", "nano", "lite", "flash", "haiku", "fast", "small", "instant",
            "turbo");

    public CompactAt {
        strong = Math.clamp(strong, MIN, MAX);
        other = Math.clamp(other, MIN, MAX);
    }

    /**
     * Whether {@code model} counts as strong: a word of its name, split at anything but a letter or digit, is a strong
     * one or it is of a strong family, and no word is light ({@code claude-opus-5-5}, {@code gpt-5.1},
     * {@code gemini-3-pro}; not {@code gpt-5-mini}).
     */
    public static boolean strong(String model) {
        var id = model.toLowerCase(Locale.ROOT);
        var words = List.of(id.split("[^a-z0-9]+"));
        return words.stream().noneMatch(LIGHT::contains) && (words.stream().anyMatch(STRONG::contains)
                || FAMILIES.stream().anyMatch(f -> id.matches("(.*[^a-z0-9])?" + f + "([^0-9].*)?")));
    }

    /** The share for {@code model}. */
    public int percent(String model) {
        return strong(model) ? strong : other;
    }

    /** Whether {@code used} tokens of a {@code window} are enough to sum the conversation of {@code model} up. */
    public boolean due(int used, int window, String model) {
        return window > 0 && used >= percent(model) / 100.0 * window;
    }
}
