package lotus.pad;

import java.util.Objects;
import lotus.agent.Session;

/**
 * How much of the model's window a session uses, and how sure that is. Pure: the numbers come from the session's
 * {@link Session.Usage} and the window from, in this order, what the backend reported, what the service's list of
 * models says, the table of models the program knows; a model in none of them has no window, and nothing is made up.
 *
 * @param usage  the session's counts
 * @param window the size of the window, {@code 0} when nothing says
 * @param source where {@code window} comes from
 */
record ContextUse(Session.Usage usage, int window, Source source) {

    /** Where the window's size comes from. */
    enum Source {
        /** The backend said so while it worked (Codex's token usage, Claude Code's result). */
        REPORTED,
        /** The service's list of models says so. */
        LISTED,
        /** The program's own table of models: a good guess, not a report. */
        TABLE,
        /** Nothing says. */
        UNKNOWN
    }

    /** How worried to look. */
    enum Level {
        NORMAL, WARNING, DANGER
    }

    /** From here the bar warns: the window is filling, whatever share the conversation is summed up at. */
    static final double WARN_AT = 0.7;

    /** From here the bar says danger: the window is nearly full. */
    static final double DANGER_AT = 0.95;

    ContextUse {
        Objects.requireNonNull(usage, "usage");
        Objects.requireNonNull(source, "source");
        window = Math.max(0, window);
        if (window == 0) {
            source = Source.UNKNOWN;
        }
    }

    /** The use of the shown session of {@code h}. */
    static ContextUse of(Harness.State h) {
        return of(h.session().usage(), h.model(), h.layout().chat().models().entries());
    }

    /** The use {@code usage} makes of the window of {@code model}, listed or not by {@code listed}. */
    static ContextUse of(Session.Usage usage, String model, java.util.List<lotus.agent.scope.Catalog.Entry> listed) {
        if (usage.window() > 0) {
            return new ContextUse(usage, usage.window(), Source.REPORTED);
        }
        var entry = listed.stream().filter(e -> e.id().equals(model) && e.context() > 0).findFirst();
        if (entry.isPresent()) {
            return new ContextUse(usage, entry.get().context(), Source.LISTED);
        }
        int known = HarnessView.contextWindow(model);
        return new ContextUse(usage, known, known > 0 ? Source.TABLE : Source.UNKNOWN);
    }

    /** The tokens in the window. */
    int used() {
        return usage.context();
    }

    /** Whether any call has counted the window yet. */
    boolean counted() {
        return used() > 0;
    }

    /** Whether a share of the window can be said at all. */
    boolean known() {
        return window > 0;
    }

    /** The share of the window in use, from 0 to 1 (0 when the window is not known). */
    double fraction() {
        return known() ? Math.clamp(used() / (double) window, 0, 1) : 0;
    }

    /** The share in whole percent, from 0 to 100. */
    int percent() {
        return (int) Math.round(100 * fraction());
    }

    /** Whether a summary of the conversation with {@code model} is made when its turn ends, at the shares {@code at}. */
    boolean due(lotus.agent.CompactAt at, String model) {
        return at.due(used(), window, model);
    }

    /** How worried to look. */
    Level level() {
        double f = fraction();
        return f >= DANGER_AT ? Level.DANGER : f >= WARN_AT ? Level.WARNING : Level.NORMAL;
    }
}
