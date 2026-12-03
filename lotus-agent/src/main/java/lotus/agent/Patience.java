package lotus.agent;

import java.time.Duration;
import java.util.Objects;

/**
 * How long a backend may stay silent in the middle of a turn. A model can think for a minute and a command can run
 * for ten without a word, so silence is first shown ("Waiting for Codex… 45 s") and only after a generous limit is
 * the turn given up, with a notice saying what happened.
 *
 * <p>Pure. Laws ({@code PatienceLawsTest}): the verdict never gets better as the silence grows; no silence under the
 * notice is shown; the limit always ends the turn.
 *
 * @param tick   how often an engine looks at the clock while it waits
 * @param notice the silence from which it is shown
 * @param limit  the silence at which the turn is given up
 */
public record Patience(Duration tick, Duration notice, Duration limit) {

    /** Five seconds between looks, shown from 15 s, given up after 10 minutes. */
    public static final Patience DEFAULT = new Patience(Duration.ofSeconds(5), Duration.ofSeconds(15),
            Duration.ofMinutes(10));

    public Patience {
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(notice, "notice");
        Objects.requireNonNull(limit, "limit");
        if (tick.isNegative() || tick.isZero() || notice.isNegative() || limit.compareTo(notice) < 0) {
            throw new IllegalArgumentException("tick > 0 and 0 <= notice <= limit: " + tick + ", " + notice + ", " + limit);
        }
    }

    /** What to do about a silence. */
    public enum Verdict {
        /** Nothing to say yet. */
        FINE,
        /** Say it is waiting. */
        WAITING,
        /** Give the turn up. */
        GIVE_UP
    }

    /** The verdict for {@code silent} without a word from the backend. */
    public Verdict judge(Duration silent) {
        if (silent.compareTo(limit) >= 0) {
            return Verdict.GIVE_UP;
        }
        return silent.compareTo(notice) >= 0 ? Verdict.WAITING : Verdict.FINE;
    }

    /** The status line for a silence of {@code silent} from {@code who}: {@code Waiting for Codex… 45 s}. */
    public static String waiting(String who, Duration silent) {
        return "Waiting for " + who + "… " + clock(silent.toSeconds());
    }

    /** What the notice says when the turn is given up. */
    public String gaveUp(String who) {
        return who + " said nothing for " + clock(limit.toSeconds()) + ", so Lotuspad ended the turn. Send your request"
                + " again to carry on.";
    }

    /** {@code seconds} as {@code 45 s}, {@code 3 min 05 s}, {@code 10 min}. */
    static String clock(long seconds) {
        if (seconds < 60) {
            return seconds + " s";
        }
        long m = seconds / 60;
        long s = seconds % 60;
        return s == 0 ? m + " min" : m + " min " + String.format("%02d s", s);
    }
}
