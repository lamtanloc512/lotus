package lotus.pad;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Result;
import lotus.kit.Kit;

/**
 * The Problems tab: every problem the language servers found, as Zed's project diagnostics show them. It is a results
 * tab ({@link References}) of kind {@link References.Kind#PROBLEMS}: the problems by file, each with the lines around
 * it and its message under the line it starts on, the tab itself titled by the counts. There is one; Show Problems
 * opens it, or shows it where it is. It follows the servers: once their problems rest for {@link #REST} it reads them
 * again, keeping its folds, filter and place.
 *
 * <p>Pure: the one effect is reading the files' lines ({@link References#load}), a command.
 */
final class Problems {

    private Problems() {
    }

    /** How long the servers' problems rest before the tab reads them again. */
    static final Duration REST = Duration.ofMillis(300);

    /** The severity choices of the Problems tab, with informational diagnostics and hints grouped as notes. */
    enum SeverityFilter {
        ALL, ERRORS, WARNINGS, NOTES;

        boolean matches(Lsp.Severity severity) {
            return switch (this) {
                case ALL -> true;
                case ERRORS -> severity == Lsp.Severity.ERROR;
                case WARNINGS -> severity == Lsp.Severity.WARNING;
                case NOTES -> severity == Lsp.Severity.INFO || severity == Lsp.Severity.HINT;
            };
        }
    }

    sealed interface Msg extends Pad.Msg permits Due, Read {
    }

    /** The problems were {@code problems} {@link #REST} ago: read them again if they still are. */
    record Due(Map<Path, List<Lsp.Diagnostic>> problems) implements Msg {
    }

    /** The lines of the problems' files were read; {@code show} brings the tab forward. */
    record Read(boolean show, Result<References.Loaded> result) implements Msg {
    }

    static boolean background(Msg msg) {
        return msg instanceof Due || msg instanceof Read r && !r.show();
    }

    /** What the tab answers. */
    static References.Query query(Path root) {
        return new References.Query(References.Kind.PROBLEMS, "problem", "Problems", "", root, new Lsp.Pos(0, 0));
    }

    /** The Problems tab, if it is open. */
    static Optional<Pad.Results> tab(Pad.Model m) {
        return m.docs().stream().filter(t -> t instanceof Pad.Results r && r.view().query().kind() == References.Kind.PROBLEMS)
                .map(t -> (Pad.Results) t).findFirst();
    }

    /** Show Problems: the tab where it is, focused; else read the problems' files and open it. */
    static Next<Pad.Model, Pad.Msg> show(Pad.Model m) {
        var open = tab(m);
        if (open.isPresent()) {
            return Next.of(reveal(m.panel(Pad.Panel.NONE), open.get().id()));
        }
        return Next.of(m.panel(Pad.Panel.NONE), read(m, true));
    }

    /** After the problems changed to those of {@code m}: with the tab open, look again once they rest. */
    static Next<Pad.Model, Pad.Msg> follow(Pad.Model m) {
        return tab(m).isPresent() ? Next.of(m, Cmd.after(REST, new Due(m.code().problems()))) : Next.of(m);
    }

    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
        return switch (msg) {
            case Due(var problems) -> tab(m).isPresent() && m.code().problems() == problems
                    ? Next.of(m, read(m, false)) : Next.of(m);
            case Read(var show, var result) -> result.fold(loaded -> {
                var open = tab(m);
                if (open.isPresent()) {
                    var next = m.with(open.get().view(open.get().view().reloaded(loaded)));
                    return Next.of(show ? reveal(next, open.get().id()) : next);
                }
                return show ? Next.of(opened(m, loaded)) : Next.of(m);
            }, e -> show ? Toasts.show(m, Kit.Tone.ERROR, "Could not list the problems", e) : Next.of(m));
        };
    }

    /** The command that reads the lines of the files with problems, as they are open or on disk. */
    private static Cmd<Pad.Msg> read(Pad.Model m, boolean show) {
        var hits = References.problems(m.code().problems());
        var q = query(m.root());
        var root = m.root();
        var open = References.openTexts(m);
        return Cmd.perform(() -> References.load(hits, q, root, open), r -> new Read(show, r));
    }

    /** The tab made for {@code loaded}: kept, never replaced by a search; in the results' own pane when there is one. */
    private static Pad.Model opened(Pad.Model m, References.Loaded loaded) {
        int origin = m.tab().map(Pad.Tab::id).orElse(-1);
        var view = References.View.of(query(m.root()), loaded, m.root(), origin);
        var tab = new Pad.Results(m.nextId(), view, false, false);
        var next = m.added(tab);
        var pane = References.resultsPane(m, -1);
        return pane.isEmpty() ? next : next.panes(next.panes().show(pane.get(), tab.id()).focus(pane.get()));
    }

    /** The tab {@code id} shown, in the pane that holds it, which takes the focus. */
    private static Pad.Model reveal(Pad.Model m, int id) {
        var holding = m.panes().holding(id);
        var p = holding.isEmpty() ? m.panes() : m.panes().focus(holding.getFirst().id()).show(holding.getFirst().id(), id);
        for (int i = 0; i < m.docs().size(); i++) {
            if (m.docs().get(i).id() == id) {
                return m.panes(p).docs(m.docs(), i);
            }
        }
        return m;
    }
}
