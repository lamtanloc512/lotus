package lotus.api;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Objects;

/**
 * Something that threw where nothing should: in {@code update}, a view, layout, the interaction machine, drawing
 * or a command. The runtime keeps going (the state before the failure stays, the last good frame stays on screen)
 * and hands the fault to the host, which logs it, and to the program, which may show it
 * ({@link Program#withFaults}).
 *
 * <p>Value type: immutable. It holds the exception as text, so it can be kept, compared and sent as a message.
 *
 * @param phase   where it happened
 * @param subject what was being handled: a message's class, an event's, a command's origin; empty if nothing
 * @param kind    the exception's class name
 * @param message the exception's message, empty if it had none
 * @param trace   the whole stack trace, causes included
 */
public record Fault(Phase phase, String subject, String kind, String message, String trace) {

    /** Where a fault happened. */
    public enum Phase {
        /** The program's {@code update}. */
        UPDATE,
        /** The program's {@code view}. */
        VIEW,
        /** Measuring and placing the tree. */
        LAYOUT,
        /** The interaction machine handling an input event or a tick. */
        INPUT,
        /** Working out what to draw (the overlay) or drawing it. */
        DRAW,
        /** A command or a stream, on its own thread, or turning its outcome into a message. */
        COMMAND,
        /** A thread that ended with an exception nobody caught. */
        THREAD
    }

    public Fault {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(trace, "trace");
    }

    /** The fault {@code error} makes in {@code phase} while handling {@code subject}. */
    public static Fault of(Phase phase, String subject, Throwable error) {
        Objects.requireNonNull(error, "error");
        var out = new StringWriter();
        try (var writer = new PrintWriter(out)) {
            error.printStackTrace(writer);
        }
        return new Fault(phase, subject, error.getClass().getName(), error.getMessage() == null ? "" : error.getMessage(),
                out.toString());
    }

    /** The name of {@code value}'s class without its package, for a subject: {@code Code.Hovered}. */
    public static String nameOf(Object value) {
        if (value == null) {
            return "";
        }
        var name = value.getClass().getName();
        int lambda = name.indexOf("$$Lambda");
        if (lambda >= 0) {
            name = name.substring(0, lambda);
        }
        return name.substring(name.lastIndexOf('.') + 1).replace('$', '.');
    }

    /**
     * One line: {@code update failed (Pad.Opened): IllegalStateException: ...}, or for a view or layout, which draws
     * the state a message left, {@code view failed (after Pad.Opened): IllegalArgumentException: ...}.
     */
    public String summary() {
        var simple = kind.substring(kind.lastIndexOf('.') + 1);
        var after = phase == Phase.VIEW || phase == Phase.LAYOUT ? "after " : "";
        return phase.name().toLowerCase(java.util.Locale.ROOT) + " failed"
                + (subject.isEmpty() ? "" : " (" + after + subject + ")")
                + ": " + simple + (message.isEmpty() ? "" : ": " + message);
    }

    /** What makes two faults the same one: the phase, the exception's class and where it was thrown. */
    public String signature() {
        int at = trace.indexOf("\tat ");
        int end = at < 0 ? -1 : trace.indexOf('\n', at);
        var top = at < 0 ? "" : trace.substring(at + 4, end < 0 ? trace.length() : end).strip();
        return phase + " " + kind + " " + top;
    }
}
