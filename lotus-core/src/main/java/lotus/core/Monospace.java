package lotus.core;

import java.util.ArrayList;
import java.util.List;

/** {@link TextMeasurer#monospace()}: its sizes and its lines come from one greedy wrap. Pure and stateless. */
final class Monospace implements TextMeasurer {

    static final Monospace INSTANCE = new Monospace();

    private Monospace() {
    }

    @Override
    public Size measure(String text, TextSpec spec, float maxWidth) {
        float advance = advance(spec);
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
    }

    @Override
    public List<Integer> lineStarts(String text, TextSpec spec, float maxWidth) {
        var starts = new ArrayList<Integer>();
        starts.add(0);
        float advance = advance(spec);
        int at = 0;
        int chars = 0; // as wrap builds each line: its characters and code points so far
        int count = 0;
        for (var word : text.split(" ", -1)) {
            int length = word.codePointCount(0, word.length());
            if (chars == 0) {
                chars = word.length();
                count = length;
            } else if ((count + 1 + length) * advance <= maxWidth) {
                chars += 1 + word.length();
                count += 1 + length;
            } else {
                starts.add(at);
                chars = word.length();
                count = length;
            }
            at += word.length() + 1;
        }
        return limited(starts, spec);
    }

    /** {@code starts} cut to {@code spec}'s most lines. */
    static List<Integer> limited(List<Integer> starts, TextSpec spec) {
        return List.copyOf(spec.maxLines() > 0 && starts.size() > spec.maxLines()
                ? starts.subList(0, spec.maxLines()) : starts);
    }

    private static float advance(TextSpec spec) {
        return Math.max(0, spec.fontSize() * 0.5f + spec.letterSpacing());
    }

    /** Greedy word wrap: words never split, spaces at line breaks are dropped. */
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
