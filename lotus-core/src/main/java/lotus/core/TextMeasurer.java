package lotus.core;

import lotus.api.FontWeight;

/**
 * Measures a run of text. An open set: a deterministic monospace measurer for the headless host and tests
 * now, a Skia-backed one in {@code lotus.render} later.
 *
 * <p>Implementations must be pure: the same arguments always give the same size.
 */
@FunctionalInterface
public interface TextMeasurer {

    /** The font size used when a text's style sets none, in logical pixels. */
    float DEFAULT_FONT_SIZE = 14f;

    /** The size of {@code text} on one line. */
    Size measure(String text, float fontSize, FontWeight weight);

    /**
     * A deterministic measurer for tests and the headless host: every code point is {@code 0.5 × fontSize}
     * wide and a line is {@code 1.25 × fontSize} tall. The weight is ignored.
     */
    static TextMeasurer monospace() {
        return (text, fontSize, weight) ->
                new Size(text.codePointCount(0, text.length()) * fontSize * 0.5f, fontSize * 1.25f);
    }
}
