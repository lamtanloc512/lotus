package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Where F8 and the next change go: the problem or the changed lines after (or before) the caret in the shown file,
 * going round at the end. Pure.
 */
final class Hops {

    private Hops() {
    }

    /**
     * The place after {@code at} among {@code places} when {@code next}, else the one before it; the first (or last)
     * place when there is none further on, so repeating the key goes round. Empty when there are no places.
     *
     * <p>Laws: the answer is one of {@code places}; going next from the answer's predecessor reaches it; with one
     * place the answer is that place.
     */
    static Optional<Lsp.Pos> around(List<Lsp.Pos> places, Lsp.Pos at, boolean next) {
        if (places.isEmpty()) {
            return Optional.empty();
        }
        var sorted = places.stream().sorted().distinct().toList();
        if (next) {
            return Optional.of(sorted.stream().filter(p -> p.compareTo(at) > 0).findFirst().orElse(sorted.getFirst()));
        }
        return Optional.of(sorted.reversed().stream().filter(p -> p.compareTo(at) < 0).findFirst()
                .orElse(sorted.getLast()));
    }

    /** The jump to the next (or previous) problem the servers found in the shown file. */
    static Optional<Pad.Msg> problem(Pad.Model m, boolean next) {
        var doc = m.doc();
        if (doc.isEmpty() || doc.get().path().isEmpty()) {
            return Optional.empty();
        }
        var file = doc.get().path().get();
        var found = m.code().of(doc.get().path());
        var starts = found.stream().map(d -> d.span().start()).toList();
        return around(starts, caret(doc.get()), next).map(p -> new Code.GoTo(file, new Lsp.Span(p, p)));
    }

    /** The jump to the start of the next (or previous) run of changed lines of the shown file. */
    static Optional<Pad.Msg> change(Pad.Model m, boolean next) {
        var doc = m.doc();
        if (doc.isEmpty() || doc.get().path().isEmpty()) {
            return Optional.empty();
        }
        var d = doc.get();
        int last = Math.max(0, d.text().lineCount() - 1);
        var starts = new ArrayList<Lsp.Pos>();
        for (var mark : Changes.marks(m.projects().changes(), d)) {
            starts.add(new Lsp.Pos(Math.min(mark.from(), last), 0));
        }
        return around(starts, caret(d), next).map(p -> new Code.GoTo(d.path().get(), new Lsp.Span(p, p)));
    }

    private static Lsp.Pos caret(Pad.Doc d) {
        var c = d.caret();
        return new Lsp.Pos(Math.max(0, c.line() - 1), Math.max(0, c.column() - 1));
    }
}
