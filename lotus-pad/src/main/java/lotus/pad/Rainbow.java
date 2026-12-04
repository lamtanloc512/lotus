package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Style;
import lotus.api.Syntax;

/**
 * A highlighter that colours brackets by how deep they nest, over another: an opener takes the colour of its depth
 * and goes one deeper, a closer comes back up and takes the colour of the depth it closes; brackets inside the other
 * highlighter's longer tokens (strings, comments) are left as they are. The depth rides in the line state's high bits,
 * the other's state in its low sixteen. Pure.
 *
 * <p>Laws ({@code RainbowLawsTest}): tokens stay sorted and apart; a line without brackets is coloured as the other
 * colours it; a closer has the colour of its opener.
 */
final class Rainbow implements Highlighter {

    private static final int LOW = 0xFFFF;
    private static final int DEEPEST = 0x7FFF;

    private static final Map<List<Object>, Rainbow> MADE = new ConcurrentHashMap<>();

    private final Highlighter inner;
    private final Syntax syntax;
    private final List<Style> styles;

    private Rainbow(Highlighter inner, Syntax syntax, List<Color> colors) {
        this.inner = inner;
        this.syntax = syntax;
        this.styles = colors.stream().map(c -> Style.empty().color(c)).toList();
    }

    /** {@code inner} with the brackets of {@code syntax} in {@code colors} by depth; the same instance for the same three. */
    static Highlighter of(Highlighter inner, Syntax syntax, List<Color> colors) {
        if (colors.isEmpty()) {
            return inner;
        }
        return MADE.computeIfAbsent(List.of(inner, syntax.brackets(), List.copyOf(colors)),
                k -> new Rainbow(inner, syntax, colors));
    }

    @Override
    public Line line(String line, int state) {
        int depth = state >>> 16;
        var below = inner.line(line, state & LOW);
        if ((below.end() & ~LOW) != 0) {
            return new Line(below.tokens(), below.end());
        }
        var out = new ArrayList<Token>(below.tokens().size() + 4);
        var tokens = below.tokens();
        int t = 0;
        for (int i = 0; i < line.length(); i++) {
            while (t < tokens.size() && tokens.get(t).end() <= i) {
                out.add(tokens.get(t++));
            }
            var covering = t < tokens.size() && tokens.get(t).start() <= i ? tokens.get(t) : null;
            if (covering != null && covering.end() - covering.start() > 1) {
                continue;
            }
            char c = line.charAt(i);
            boolean opens = syntax.isOpener(c);
            boolean closes = syntax.isCloser(c);
            if (!opens && !closes) {
                continue;
            }
            if (closes) {
                depth = Math.max(0, depth - 1);
            }
            out.add(new Token(i, i + 1, styles.get(depth % styles.size())));
            if (covering != null) {
                t++;
            }
            if (opens) {
                depth = Math.min(DEEPEST, depth + 1);
            }
        }
        while (t < tokens.size()) {
            out.add(tokens.get(t++));
        }
        return new Line(out, depth << 16 | below.end());
    }
}
