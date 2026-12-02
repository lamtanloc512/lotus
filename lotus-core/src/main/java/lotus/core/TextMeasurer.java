package lotus.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Measures text, wrapping it to a width. An open set: a deterministic monospace measurer for the headless
 * host and tests, a Skia-backed one in {@code lotus.render}.
 *
 * <p>Contract for {@link #measure}:
 * <ul>
 *   <li>Text that fits in {@code maxWidth} stays on one line at its natural width.</li>
 *   <li>Otherwise it wraps between words; the result is never wider than {@code maxWidth} unless a single
 *       word is.</li>
 *   <li>With {@code maxLines} set, text stops after that many lines (the renderer ends the last one with an
 *       ellipsis).</li>
 *   <li>The height is the number of lines times the line height.</li>
 *   <li>Widths are whole pixels, so laying the text out again at the returned width breaks the same lines.</li>
 * </ul>
 * Implementations must be pure: the same arguments always give the same size.
 */
@FunctionalInterface
public interface TextMeasurer {

    /** The font size used when a text's style sets none, in logical pixels. */
    float DEFAULT_FONT_SIZE = 14f;

    /**
     * The size of {@code text} wrapped to at most {@code maxWidth} (which may be
     * {@link Float#POSITIVE_INFINITY}).
     */
    Size measure(String text, TextSpec spec, float maxWidth);

    /**
     * The narrowest {@code text} can be without overflowing: its longest unbreakable run (its min-content
     * width). Text cut by {@code maxLines} ends in an ellipsis instead, so it can shrink to nothing.
     * Rows never shrink a text below this.
     *
     * <p>By default the width of the text measured at zero width, which suits measurers that never split a
     * word.
     */
    default float minWidth(String text, TextSpec spec) {
        return spec.maxLines() > 0 ? 0 : measure(text, spec, 0).width();
    }

    /**
     * Where a caret before UTF-16 index {@code index} of {@code text}, set on one line, stands: its distance
     * from the start of the line. Text inputs place their caret and selection with it.
     *
     * <p>By default the width of the text before {@code index}, which suits measurers whose widths do not
     * depend on what follows. Renderers that shape text override it with exact glyph positions.
     *
     * @throws IndexOutOfBoundsException if {@code index} is outside {@code [0, text.length()]}
     */
    default float caretX(String text, TextSpec spec, int index) {
        java.util.Objects.checkIndex(index, text.length() + 1);
        return index == 0 ? 0 : measure(text.substring(0, index), spec.singleLine(), Float.POSITIVE_INFINITY).width();
    }

    /**
     * The caret index nearest to {@code x} on one line of {@code text}: always a grapheme boundary, so a
     * click never lands inside an emoji or a letter with its accents.
     */
    default int indexAt(String text, TextSpec spec, float x) {
        int best = 0;
        float bestDistance = Math.abs(x);
        for (int boundary : Graphemes.boundaries(text)) {
            float d = Math.abs(caretX(text, spec, boundary) - x);
            if (d < bestDistance) {
                best = boundary;
                bestDistance = d;
            }
        }
        return best;
    }

    /**
     * A deterministic measurer for tests and the headless host: every code point advances
     * {@code 0.5 × fontSize + letterSpacing}; a line is {@code lineHeight × fontSize} tall, or
     * {@code 1.25 × fontSize} by default. Wraps greedily at spaces. The weight is ignored.
     */
    static TextMeasurer monospace() {
        return (text, spec, maxWidth) -> {
            float advance = Math.max(0, spec.fontSize() * 0.5f + spec.letterSpacing());
            float lineHeight = spec.fontSize() * (spec.lineHeight() > 0 ? spec.lineHeight() : 1.25f);
            var lines = wrap(text, advance, maxWidth);
            if (spec.maxLines() > 0 && lines.size() > spec.maxLines()) {
                lines = lines.subList(0, spec.maxLines());
            }
            int longest = 0;
            for (var line : lines) {
                longest = Math.max(longest, line.codePointCount(0, line.length()));
            }
            float width = (float) Math.ceil(longest * advance);
            if (spec.maxLines() > 0 && Float.isFinite(maxWidth)) {
                width = Math.min(width, Math.max(maxWidth, 0)); // a cut line ends in an ellipsis inside the box
            }
            return new Size(width, lines.size() * lineHeight);
        };
    }

    /** Greedy word wrap for {@link #monospace()}: words never split, spaces at line breaks are dropped. */
    private static List<String> wrap(String text, float advance, float maxWidth) {
        var lines = new ArrayList<String>();
        var line = new StringBuilder();
        for (var word : text.split(" ", -1)) {
            if (line.isEmpty()) {
                line.append(word);
                continue;
            }
            int candidate = line.codePointCount(0, line.length()) + 1 + word.codePointCount(0, word.length());
            if (candidate * advance <= maxWidth) {
                line.append(' ').append(word);
            } else {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        lines.add(line.toString());
        return lines;
    }
}
