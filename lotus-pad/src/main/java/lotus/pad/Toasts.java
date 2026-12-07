package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;

/**
 * Notifications in the corner of the window: what went wrong, what finished, what to do next, with an action
 * when there is one. Information and success hide themselves after a few seconds, warnings later, errors
 * stay until closed. Screen readers say each one as it shows, an error at once ({@link #said}); a pinned one's updates
 * in place say nothing. Pure.
 */
final class Toasts {

    private Toasts() {
    }

    /** At most this many show at once; older ones make room. */
    static final int MAX = 4;

    /**
     * One notification.
     *
     * @param id      unique for the session
     * @param tone    what it is about
     * @param title   what happened
     * @param message more, or {@code ""}
     * @param action  a button: its label and what it sends, if any
     */
    record Toast(int id, Kit.Tone tone, String title, String message, Optional<Action> action) {
        Toast {
            Objects.requireNonNull(tone, "tone");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(message, "message");
            Objects.requireNonNull(action, "action");
        }
    }

    /** A notification's button. */
    record Action(String label, Pad.Msg message) {
    }

    /** The notifications shown, oldest first, the next id, and the {@link Alerts alert} open, if any. */
    record State(List<Toast> shown, int next, Optional<Alerts.Alert> alert) {
        State {
            shown = List.copyOf(shown);
            Objects.requireNonNull(alert, "alert");
        }

        static final State EMPTY = new State(List.of(), 1, Optional.empty());

        /** With {@code shown} and {@code next}, the alert as it is. */
        State shown(List<Toast> list, int id) {
            return new State(list, id, alert);
        }

        /** With {@code a} open, or none. */
        State alert(Optional<Alerts.Alert> a) {
            return new State(shown, next, a);
        }
    }

    /** Messages of the notifications. */
    sealed interface Msg extends Pad.Msg permits Close, Act {
    }

    /**
     * Notification {@code id}'s button was pressed: it closes, then {@code message} is sent. An answered question
     * (Delete? Discard?) leaves no button behind to press twice.
     */
    record Act(int id, Pad.Msg message) implements Msg {
    }

    /** Close notification {@code id} (its button, or its time ran out). */
    record Close(int id) implements Msg {
    }

    /** How long a notification of {@code tone} stays, if it goes by itself. */
    static Optional<Duration> stays(Kit.Tone tone) {
        return switch (tone) {
            case INFO, SUCCESS -> Optional.of(Duration.ofSeconds(4));
            case WARNING -> Optional.of(Duration.ofSeconds(8));
            case ERROR -> Optional.empty();
        };
    }

    /**
     * What a screen reader says of a notification as it shows: its title, then its message, read when the reader has
     * finished what it is saying, or at once for an error. Nothing when both are blank.
     */
    static Cmd<Pad.Msg> said(Kit.Tone tone, String title, String message) {
        var head = title.strip();
        var more = message.strip();
        var text = head.isEmpty() ? more : more.isEmpty() ? head
                : head + (".:!?".indexOf(head.charAt(head.length() - 1)) >= 0 ? " " : ". ") + more;
        if (text.isEmpty()) {
            return Cmd.none();
        }
        return Cmd.announce(text, tone == Kit.Tone.ERROR ? lotus.api.Access.Politeness.ASSERTIVE
                : lotus.api.Access.Politeness.POLITE);
    }

    /** {@code m} showing a new notification, said to screen readers, and the timer that hides it. */
    static Next<Pad.Model, Pad.Msg> show(Pad.Model m, Kit.Tone tone, String title, String message,
                                         Optional<Action> action) {
        var s = m.toasts();
        var list = new ArrayList<Toast>();
        for (var t : s.shown()) {
            if (!(t.title().equals(title) && t.message().equals(message))) { // the same one again moves to the end
                list.add(t);
            }
        }
        var toast = new Toast(s.next(), tone, title, message, action);
        list.add(toast);
        while (list.size() > MAX) {
            list.removeFirst();
        }
        var next = m.toasts(s.shown(list, s.next() + 1));
        var say = said(tone, title, message);
        return Next.of(next, stays(tone).map(d -> say.combine(Cmd.after(d, new Close(toast.id())))).orElse(say));
    }

    /**
     * {@code m} showing a notification that stays until {@link #replace} changes it or the user closes it: for work under way
     * (a download), said to screen readers once. Its id is {@code m.toasts().next()} as {@code m} was.
     */
    static Next<Pad.Model, Pad.Msg> pin(Pad.Model m, Kit.Tone tone, String title, String message) {
        var s = m.toasts();
        var list = new ArrayList<>(s.shown());
        list.add(new Toast(s.next(), tone, title, message, Optional.empty()));
        while (list.size() > MAX) {
            list.removeFirst();
        }
        return Next.of(m.toasts(s.shown(list, s.next() + 1)), said(tone, title, message));
    }

    /**
     * Notification {@code id} with a new tone, text and action, in its place. While {@code pinned} it stays and says
     * nothing; otherwise it is said and hides after the tone's time as any does. When the user closed it meanwhile, a pinned update says nothing and a final one
     * shows as a new notification.
     */
    static Next<Pad.Model, Pad.Msg> replace(Pad.Model m, int id, Kit.Tone tone, String title, String message,
                                            Optional<Action> action, boolean pinned) {
        var s = m.toasts();
        var list = new ArrayList<>(s.shown());
        int at = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id() == id) {
                at = i;
            }
        }
        if (at < 0) {
            return pinned ? Next.of(m) : show(m, tone, title, message, action);
        }
        list.set(at, new Toast(id, tone, title, message, action));
        var next = m.toasts(s.shown(list, s.next()));
        if (pinned) {
            return Next.of(next);
        }
        var say = said(tone, title, message);
        return Next.of(next, stays(tone).map(d -> say.combine(Cmd.after(d, new Close(id)))).orElse(say));
    }

    /** {@link #replace} without an action. */
    static Next<Pad.Model, Pad.Msg> replace(Pad.Model m, int id, Kit.Tone tone, String title, String message,
                                            boolean pinned) {
        return replace(m, id, tone, title, message, Optional.empty(), pinned);
    }

    /** {@link #show} without an action. */
    static Next<Pad.Model, Pad.Msg> show(Pad.Model m, Kit.Tone tone, String title, String message) {
        return show(m, tone, title, message, Optional.empty());
    }

    /** {@code next} with a notification shown too. */
    static Next<Pad.Model, Pad.Msg> also(Next<Pad.Model, Pad.Msg> next, Kit.Tone tone, String title, String message) {
        var shown = show(next.state(), tone, title, message);
        return Next.of(shown.state(), next.cmd().combine(shown.cmd()));
    }

    /** {@link Close} here; {@link Act} closes and hands its message back for the caller to send. */
    static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
        return switch (msg) {
            case Close(var id) -> Next.of(closed(m, id));
            case Act(var id, var message) -> Next.of(closed(m, id));
        };
    }

    private static Pad.Model closed(Pad.Model m, int id) {
        var list = new ArrayList<>(m.toasts().shown());
        list.removeIf(t -> t.id() == id);
        return m.toasts(m.toasts().shown(list, m.toasts().next()));
    }

    /** The notifications, as a layer over everything, if any show. */
    static Optional<lotus.api.Node<Pad.Msg>> layer(Pad.Model m, Kit<Pad.Msg> k) {
        if (m.toasts().shown().isEmpty()) {
            return Optional.empty();
        }
        var cards = new ArrayList<lotus.api.Node.Keyed<Pad.Msg>>();
        for (var t : m.toasts().shown()) {
            cards.add(k.toast(t.tone(), t.title(), t.message(),
                    t.action().map(a -> Map.entry(a.label(), (Pad.Msg) new Act(t.id(), a.message()))),
                    new Close(t.id())).key(t.id()));
        }
        return Optional.of(k.toasts(cards));
    }
}
