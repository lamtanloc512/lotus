package lotus.pad;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import lotus.api.TextRange;

/**
 * A snippet as a language server writes it ({@code for (${1:int} ${2:i} = 0; $2 < ${3:n}; $2++) {\n\t$0\n}}), read:
 * the text it types and its tab stops, the places Tab walks through. A value.
 *
 * <p>What is read: {@code $n} and {@code ${n}} (a stop), {@code ${n:placeholder}} (nested), {@code ${n|one,two|}} (a
 * choice: its first), {@code $name}, {@code ${name}} and {@code ${name:default}} (a variable: its default, else
 * nothing), and {@code \} before {@code $ } \ , |}. Anything else is text, so a lone {@code $} stays.
 *
 * <p>Laws ({@code SnippetLawsTest}): text with neither {@code $} nor {@code \} reads as itself with one stop at its end;
 * every range lies in the text; the stops are numbered upwards with the final one ({@code $0}, or the end when the
 * snippet has none) last; the ranges of one stop are in order, do not overlap, and hold the same text (a stop written
 * again mirrors the first placeholder given for it).
 *
 * @param text  what is typed
 * @param stops the tab stops in the order Tab visits them, the final one last
 */
record Snippet(String text, List<Stop> stops) {

    Snippet {
        Objects.requireNonNull(text, "text");
        stops = List.copyOf(stops);
    }

    /**
     * A tab stop.
     *
     * @param number its number in the snippet, {@code 0} for the final one
     * @param ranges where it is in the text, in order: more than one when it is written more than once
     */
    record Stop(int number, List<TextRange> ranges) {
        Stop {
            ranges = List.copyOf(ranges);
        }
    }

    /** {@code text} as a snippet with no stops but the end. */
    static Snippet plain(String text) {
        return new Snippet(text, List.of(new Stop(0, List.of(new TextRange(text.length(), text.length())))));
    }

    /** Whether there is anywhere to go with Tab but the end. */
    boolean hasStops() {
        return stops.size() > 1 || stops.getFirst().ranges().size() > 1 || !stops.getFirst().ranges().getFirst()
                .equals(new TextRange(text.length(), text.length()));
    }

    /** Reads {@code source}, a snippet in the protocol's syntax. Never fails: what does not read is text. */
    static Snippet parse(String source) {
        var parts = new Reader(source).parts(false);
        var bodies = new HashMap<Integer, List<Part>>();
        collect(parts, bodies);
        var out = new StringBuilder();
        var ranges = new TreeMap<Integer, List<TextRange>>();
        render(parts, bodies, out, ranges, new ArrayList<>());
        var stops = new ArrayList<Stop>();
        ranges.forEach((n, r) -> {
            if (n != 0) {
                stops.add(new Stop(n, r));
            }
        });
        var last = ranges.get(0);
        stops.add(new Stop(0, last == null ? List.of(new TextRange(out.length(), out.length())) : List.of(last.getFirst())));
        return new Snippet(out.toString(), stops);
    }

    private sealed interface Part {
    }

    private record Text(String text) implements Part {
    }

    /** A stop: its body is empty when it was written bare ({@code $1}); every mention shows the first one given. */
    private record Tab(int number, List<Part> body, boolean given) implements Part {
    }

    private record Variable(List<Part> otherwise) implements Part {
    }

    /** The first placeholder given for each stop, which its bare mentions mirror. */
    private static void collect(List<Part> parts, Map<Integer, List<Part>> bodies) {
        for (var p : parts) {
            switch (p) {
                case Tab t -> {
                    if (t.given()) {
                        bodies.putIfAbsent(t.number(), t.body());
                    }
                    collect(t.body(), bodies);
                }
                case Variable v -> collect(v.otherwise(), bodies);
                case Text ignored -> {
                }
            }
        }
    }

    private static void render(List<Part> parts, Map<Integer, List<Part>> bodies, StringBuilder out,
                               TreeMap<Integer, List<TextRange>> ranges, List<Integer> inside) {
        for (var p : parts) {
            switch (p) {
                case Text t -> out.append(t.text());
                case Variable v -> render(v.otherwise(), bodies, out, ranges, inside);
                case Tab t -> {
                    if (inside.contains(t.number())) {
                        continue; // a stop inside its own placeholder: nothing, rather than without end
                    }
                    int from = out.length();
                    var body = bodies.getOrDefault(t.number(), t.body());
                    inside.add(t.number());
                    render(body, bodies, out, ranges, inside);
                    inside.removeLast();
                    var mine = ranges.computeIfAbsent(t.number(), n -> new ArrayList<>());
                    var range = new TextRange(from, out.length());
                    if (mine.isEmpty() || mine.getLast().end() <= from) {
                        mine.add(range);
                    }
                }
            }
        }
    }

    /** Reads the protocol's grammar left to right, by hand: it is small and must never fail. */
    private static final class Reader {
        private final String s;
        private int i;

        Reader(String s) {
            this.s = s;
        }

        /** Parts up to the end, or up to the {@code }} that closes a placeholder when {@code nested}. */
        List<Part> parts(boolean nested) {
            var out = new ArrayList<Part>();
            var text = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length() && "$}\\,|".indexOf(s.charAt(i + 1)) >= 0) {
                    text.append(s.charAt(i + 1));
                    i += 2;
                } else if (nested && c == '}') {
                    break;
                } else if (c == '$') {
                    int at = i;
                    var part = dollar();
                    if (part == null) {
                        i = at + 1;
                        text.append('$');
                    } else {
                        if (!text.isEmpty()) {
                            out.add(new Text(text.toString()));
                            text.setLength(0);
                        }
                        out.add(part);
                    }
                } else {
                    text.append(c);
                    i++;
                }
            }
            if (!text.isEmpty()) {
                out.add(new Text(text.toString()));
            }
            return out;
        }

        /** What a {@code $} at {@code i} starts, or {@code null} when it is only a dollar. */
        private Part dollar() {
            i++;
            if (i >= s.length()) {
                return null;
            }
            if (Character.isDigit(s.charAt(i))) {
                return new Tab(number(), List.of(), false);
            }
            if (isNameStart(s.charAt(i))) {
                name();
                return new Variable(List.of());
            }
            if (s.charAt(i) != '{' || i + 1 >= s.length()) {
                return null;
            }
            i++;
            if (Character.isDigit(s.charAt(i))) {
                int n = number();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return new Tab(n, List.of(), false);
                }
                if (i < s.length() && s.charAt(i) == ':') {
                    i++;
                    var body = parts(true);
                    return close() ? new Tab(n, body, true) : null;
                }
                if (i < s.length() && s.charAt(i) == '|') {
                    i++;
                    var first = choice();
                    return first == null ? null : new Tab(n, List.of(new Text(first)), true);
                }
                return null;
            }
            if (isNameStart(s.charAt(i))) {
                name();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return new Variable(List.of());
                }
                if (i < s.length() && s.charAt(i) == ':') {
                    i++;
                    var otherwise = parts(true);
                    return close() ? new Variable(otherwise) : null;
                }
            }
            return null;
        }

        private boolean close() {
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return true;
            }
            return false;
        }

        /** The first option of {@code one,two|}}, the reader past it; {@code null} when it does not close. */
        private String choice() {
            var options = new ArrayList<String>();
            var one = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length() && "$}\\,|".indexOf(s.charAt(i + 1)) >= 0) {
                    one.append(s.charAt(i + 1));
                    i += 2;
                } else if (c == ',') {
                    options.add(one.toString());
                    one.setLength(0);
                    i++;
                } else if (c == '|') {
                    options.add(one.toString());
                    i++;
                    return close() ? options.getFirst() : null;
                } else {
                    one.append(c);
                    i++;
                }
            }
            return null;
        }

        private int number() {
            long n = 0;
            while (i < s.length() && Character.isDigit(s.charAt(i))) {
                n = Math.min(Integer.MAX_VALUE, n * 10 + (s.charAt(i) - '0'));
                i++;
            }
            return (int) n;
        }

        private void name() {
            while (i < s.length() && (isNameStart(s.charAt(i)) || Character.isDigit(s.charAt(i)))) {
                i++;
            }
        }

        private static boolean isNameStart(char c) {
            return c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
        }
    }
}
