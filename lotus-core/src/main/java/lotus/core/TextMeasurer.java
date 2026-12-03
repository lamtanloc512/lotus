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
     * Where each line of {@code text} wrapped to {@code maxWidth} begins, as {@link #measure} breaks it: UTF-16
     * indices, the first 0, each greater than the one before; as many as the lines {@code measure} counts (at most
     * {@code maxLines}). A selection of rendered text maps points to indices and back with it, line by line.
     *
     * <p>By default a greedy wrap at spaces, measuring each line as it grows, which suits measurers that break
     * lines that way. Renderers that lay out paragraphs override it with their own lines.
     */
    default List<Integer> lineStarts(String text, TextSpec spec, float maxWidth) {
        var line = spec.singleLine();
        var starts = new ArrayList<Integer>();
        starts.add(0);
        int start = 0;
        int search = 0;
        while (true) {
            int space = text.indexOf(' ', search);
            if (space < 0) {
                break;
            }
            int next = text.indexOf(' ', space + 1);
            int end = next < 0 ? text.length() : next;
            if (measure(text.substring(start, end), line, Float.POSITIVE_INFINITY).width() > maxWidth
                    && space > start) {
                start = space + 1;
                starts.add(start);
            }
            search = space + 1;
        }
        return Monospace.limited(starts, spec);
    }

    /**
     * A deterministic measurer for tests and the headless host: every code point advances
     * {@code 0.5 × fontSize + letterSpacing}; a line is {@code lineHeight × fontSize} tall, or
     * {@code 1.25 × fontSize} by default. Wraps greedily at spaces. The weight is ignored.
     */
    static TextMeasurer monospace() {
        return Monospace.INSTANCE;
    }
}
