package lotus.desktop;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import lotus.core.Probe;

/**
 * A probe that passes everything on and keeps the phases of the work in hand that took {@link #KEPT_MS} or more,
 * for the render log to say where a slow frame's time went.
 *
 * <p>Engine (OOP), UI thread only, like the probe it wraps. Keeps at most {@link #MAX} phases between two calls of
 * {@link #take}.
 */
final class FrameTrace implements Probe {

    /** A phase this long or longer is kept. */
    static final double KEPT_MS = 1.0;

    /** At most this many phases are kept. */
    static final int MAX = 32;

    private final Probe next;
    private final String[] phases = new String[64];
    private final String[] subjects = new String[64];
    private final long[] starts = new long[64];
    private final List<String> kept = new ArrayList<>();
    private int depth;

    FrameTrace(Probe next) {
        this.next = Objects.requireNonNull(next, "next");
    }

    @Override
    public void begin(String phase, String subject) {
        next.begin(phase, subject);
        if (depth < phases.length) {
            phases[depth] = phase;
            subjects[depth] = subject;
            starts[depth] = System.nanoTime();
        }
        depth++;
    }

    @Override
    public void end() {
        next.end();
        if (depth == 0) {
            return;
        }
        depth--;
        if (depth >= phases.length) {
            return;
        }
        double millis = (System.nanoTime() - starts[depth]) / 1e6;
        if (millis >= KEPT_MS && kept.size() < MAX) {
            kept.add(String.format(Locale.ROOT, "%s%s %.1f", phases[depth],
                    subjects[depth].isEmpty() ? "" : " " + subjects[depth], millis));
        }
    }

    @Override
    public void command(String subject, long nanos) {
        next.command(subject, nanos);
    }

    /** The phases kept since the last call, inner ones first, and forgets them. */
    String take() {
        var text = String.join(", ", kept);
        kept.clear();
        return text;
    }
}
