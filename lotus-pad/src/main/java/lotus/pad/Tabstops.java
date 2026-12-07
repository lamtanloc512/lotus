package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Delta;
import lotus.api.TextRange;

/**
 * A snippet being filled in, in one document: the places Tab visits, in order, the final one last, and which one the
 * user is at. A value; the editor steps it with Tab and Shift-Tab and carries it through every edit.
 *
 * <p>Laws ({@code TabstopsLawsTest}): carried through an edit, every place lies in the new text; text typed over the
 * place the user is at is that place afterwards; an edit that touches no place moves the places after it by what it
 * added or removed and leaves those before it alone; Tab from the final place ends it, Shift-Tab never leaves the first.
 *
 * @param doc    the document the snippet was typed in
 * @param places where each stop is (the first range of each), in the order Tab visits them
 * @param at     the index in {@code places} the user is at
 */
record Tabstops(int doc, List<TextRange> places, int at) {

    Tabstops {
        places = List.copyOf(places);
        if (places.isEmpty() || at < 0 || at >= places.size()) {
            throw new IllegalArgumentException("no place " + at + " among " + places.size());
        }
    }

    /**
     * The stops of a snippet typed at text index {@code start} of document {@code doc}, the user at the first; none when
     * the snippet has no stop but its end.
     */
    static Optional<Tabstops> of(int doc, int start, List<Snippet.Stop> stops) {
        if (stops.size() < 2) {
            return Optional.empty();
        }
        var places = new ArrayList<TextRange>(stops.size());
        for (var s : stops) {
            var r = s.ranges().getFirst();
            places.add(new TextRange(start + r.start(), start + r.end()));
        }
        return Optional.of(new Tabstops(doc, places, 0));
    }

    /** Where the user is. */
    TextRange current() {
        return places.get(at);
    }

    /** Whether the user is at the final place, where Tab ends the snippet. */
    boolean atEnd() {
        return at == places.size() - 1;
    }

    /** One place on; none past the final one. */
    Optional<Tabstops> next() {
        return atEnd() ? Optional.empty() : Optional.of(new Tabstops(doc, places, at + 1));
    }

    /** One place back, staying at the first. */
    Tabstops previous() {
        return new Tabstops(doc, places, Math.max(0, at - 1));
    }

    /** Whether text index {@code index} is within the snippet, from its first place to its last. */
    boolean holds(int index) {
        int from = Integer.MAX_VALUE;
        int to = 0;
        for (var p : places) {
            from = Math.min(from, p.start());
            to = Math.max(to, p.end());
        }
        return index >= from && index <= to;
    }

    /**
     * These places in the text after {@code delta}. The place the user is at takes in text typed at either of its ends;
     * the others do not, so a place right after it stays after what was typed.
     */
    Tabstops through(Delta delta) {
        Objects.requireNonNull(delta, "delta");
        var moved = new ArrayList<TextRange>(places.size());
        for (int i = 0; i < places.size(); i++) {
            var p = places.get(i);
            boolean mine = i == at;
            int from = delta.map(p.start(), mine ? Delta.Bias.BEFORE : Delta.Bias.AFTER);
            int to = Math.max(from, delta.map(p.end(), mine ? Delta.Bias.AFTER : Delta.Bias.BEFORE));
            moved.add(new TextRange(from, to));
        }
        return new Tabstops(doc, moved, at);
    }

    /** These places moved by {@code by} characters: text was added or removed before all of them. */
    Tabstops shifted(int by) {
        var moved = new ArrayList<TextRange>(places.size());
        for (var p : places) {
            moved.add(new TextRange(Math.max(0, p.start() + by), Math.max(0, p.end() + by)));
        }
        return new Tabstops(doc, moved, at);
    }
}
