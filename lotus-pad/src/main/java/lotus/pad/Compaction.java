package lotus.pad;

import java.util.Objects;
import lotus.agent.CompactAt;
import lotus.agent.Session;

/**
 * Summing a session's conversation up in the background (state machine, pure). When a turn ends with the context
 * at the model's share ({@link CompactAt}), or when the user asks, the model sums up what was said so far while the
 * session goes on; nothing waits for it. A summary the user asked for is taken in at once. One made because the
 * context filled is offered in the chat, and the user chooses: the model reads the summary and what follows it
 * ({@link #take}), or the whole conversation as before ({@link Declined}), in which case nothing is offered again
 * until the context has grown by {@link #STEP} of the window. The user may change their mind either way: a kept
 * conversation keeps its summary at hand ({@link Declined#kept}), to be taken in later, and a summary taken in can be
 * taken out again while it is the last one ({@link #undo}), which keeps it at hand in the same way. A summary is
 * taken in only while the session is idle (a running turn takes it when it ends) and only while the conversation it
 * sums up is still there: a rewind drops it. When the context reaches {@link #FORCE} with a summary waiting, it is
 * taken in without asking, so a session never runs out of room for want of a press.
 *
 * <p>Laws (in {@code CompactionLawsTest}): a summary sums up exactly the items before the place it is put, which is
 * where the conversation stood when it was asked for; it is put in only while those items are unchanged; taking it in
 * adds one item and moves nothing; a declined summary is not offered again before the context grows by a step;
 * nothing starts while a summary is being made or waits; taking a summary out gives back the session it went into,
 * and taking the summary it keeps in again gives back the session it was taken out of.
 */
final class Compaction {

    private Compaction() {
    }

    /** How far past a declined offer the context must grow before another is made, as a share of the window. */
    static final double STEP = 0.1;
    /** From here a waiting summary is taken in without asking. */
    static final double FORCE = 0.95;

    /** Why a summary is made. */
    enum Reason {
        /** The context reached the model's share. */
        FULL,
        /** The user asked (Compact Conversation, {@code /compact}). */
        ASKED
    }

    /** Where a session's summary stands. */
    sealed interface State {
    }

    /** No summary being made or waiting. */
    record Idle() implements State {
    }

    /**
     * A summary of the first {@code upTo} items being made.
     *
     * @param last the item before the place the summary goes, by identity, to tell the conversation is still there
     */
    record Running(int upTo, Session.Item last, Reason reason) implements State {
        public Running {
            Objects.requireNonNull(last, "last");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * A summary of the first {@code upTo} items, waiting for the user or for the turn to end.
     *
     * @param take whether it goes in when the session is next idle (the user chose it, or asked for it)
     */
    record Ready(int upTo, Session.Item last, Reason reason, String summary, boolean take) implements State {
        public Ready {
            Objects.requireNonNull(last, "last");
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(summary, "summary");
        }
    }

    /**
     * The user kept the whole conversation when it held {@code context} tokens.
     *
     * @param kept the summary left unused, still there to be taken in if the user changes their mind
     */
    record Declined(int context, java.util.Optional<Ready> kept) implements State {
        public Declined {
            Objects.requireNonNull(kept, "kept");
        }

        Declined(int context) {
            this(context, java.util.Optional.empty());
        }
    }

    /** A summary taken out again: the session without it, and the summary, unused, to be taken in later. */
    record Undone(Session session, Ready summary) {
        public Undone {
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(summary, "summary");
        }
    }

    /** The state of a session nothing was asked of. */
    static final State IDLE = new Idle();

    /** Whether a summary is being made or waits. */
    static boolean busy(State s) {
        return s instanceof Running || s instanceof Ready;
    }

    /**
     * Whether a summary should be made for {@code session} now that a turn ended with {@code use}, for a model whose
     * share {@code at} gives.
     */
    static boolean wanted(State s, Session session, ContextUse use, CompactAt at, String model) {
        if (!said(session, session.items().size()) || !at.due(use.used(), use.window(), model)) {
            return false;
        }
        return switch (s) {
            case Idle i -> true;
            case Declined(var context, var kept) -> use.used() >= context + STEP * use.window();
            case Running r -> false;
            case Ready r -> false;
        };
    }

    /**
     * A summary of {@code session} as it stands, for {@code reason}: of every item but the steers not read yet, which
     * the model has still to see; empty when nothing was said since the last summary.
     */
    static java.util.Optional<Running> start(Session session, Reason reason) {
        int upTo = session.items().size() - session.waiting().size();
        return said(session, upTo) ? java.util.Optional.of(new Running(upTo, session.items().get(upTo - 1), reason))
                : java.util.Optional.empty();
    }

    /** Whether the first {@code upTo} items hold a request after the last summary among them. */
    static boolean said(Session session, int upTo) {
        var items = session.items();
        for (int i = Math.min(upTo, items.size()) - 1; i >= 0; i--) {
            switch (items.get(i)) {
                case Session.Summary x -> {
                    return false;
                }
                case Session.User x -> {
                    return true;
                }
                default -> {
                }
            }
        }
        return false;
    }

    /** What the model is asked to sum up for {@code r}: the conversation of the items it covers. */
    static String request(Session session, Running r) {
        return lotus.agent.Replay.summaryRequest(session.first(r.upTo()));
    }

    /** Whether the items a summary covers are still the first of {@code session}. */
    static boolean fits(int upTo, Session.Item last, Session session) {
        return upTo >= 1 && upTo <= session.items().size() && session.items().get(upTo - 1) == last;
    }

    /** The state once the summary {@code r} asked for came back as {@code summary}; idle when it no longer fits. */
    static State made(Running r, String summary, Session session) {
        return fits(r.upTo(), r.last(), session)
                ? new Ready(r.upTo(), r.last(), r.reason(), summary, r.reason() == Reason.ASKED) : IDLE;
    }

    /** {@code r} chosen by the user: it goes in when the session is next idle. */
    static Ready chosen(Ready r) {
        return new Ready(r.upTo(), r.last(), r.reason(), r.summary(), true);
    }

    /**
     * Whether {@code r} goes into {@code session} now: the session is idle and either the user chose it or the
     * context reached {@link #FORCE}.
     */
    static boolean due(Ready r, Session session, ContextUse use) {
        return !session.busy() && (r.take() || use.known() && use.fraction() >= FORCE);
    }

    /**
     * The summary that waits for the user in {@code s}: one offered, or one the user kept aside, while the
     * conversation it sums up is still the first of {@code session}.
     */
    static java.util.Optional<Ready> waiting(State s, Session session) {
        var r = switch (s) {
            case Ready x -> java.util.Optional.of(x);
            case Declined d -> d.kept();
            case Idle i -> java.util.Optional.<Ready>empty();
            case Running x -> java.util.Optional.<Ready>empty();
        };
        return r.filter(x -> fits(x.upTo(), x.last(), session));
    }

    /**
     * The summary at {@code at} in {@code session} taken out, when it is the last summary and something comes before
     * it: what the model reads from then on is the whole conversation again.
     */
    static java.util.Optional<Undone> undo(Session session, int at) {
        var items = session.items();
        if (at < 1 || at >= items.size() || !(items.get(at) instanceof Session.Summary summary)
                || items.subList(at + 1, items.size()).stream().anyMatch(i -> i instanceof Session.Summary)) {
            return java.util.Optional.empty();
        }
        var back = session.withoutSummary(at);
        return java.util.Optional.of(new Undone(back,
                new Ready(at, back.items().get(at - 1), Reason.FULL, summary.text(), false)));
    }

    /** {@code session} with {@code r} taken in, or as it is when the conversation it sums up is no longer there. */
    static Session take(Ready r, Session session) {
        return fits(r.upTo(), r.last(), session) ? session.summedUp(r.summary(), r.upTo()) : session;
    }
}
