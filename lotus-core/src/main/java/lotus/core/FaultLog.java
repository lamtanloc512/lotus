package lotus.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lotus.api.Fault;

/**
 * Which faults have been seen, how often, and when each was last told: so a fault thrown on every frame is told
 * once (and again after {@link #QUIET} seconds while it lasts), not five hundred times.
 *
 * <p>Value type: immutable; {@link #note} returns a new log. Bounded to {@link #MAX} signatures, the one seen
 * longest ago dropped first.
 *
 * @param seen each signature's count and the time (seconds) it was last told, oldest told first
 */
public record FaultLog(Map<String, Seen> seen) {

    /** Seconds after which a fault that keeps happening is told again. */
    public static final double QUIET = 60;

    /** The most signatures kept. */
    public static final int MAX = 64;

    /** An empty log. */
    public static final FaultLog EMPTY = new FaultLog(Map.of());

    /** One signature's tally: how many times, and when it was last told. */
    public record Seen(int count, double told) {
    }

    /** What {@link #note} decided: the new log, whether to tell (log the stack, show the program) and the count. */
    public record Noted(FaultLog log, boolean tell, int count) {
    }

    public FaultLog {
        seen = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(seen, "seen")));
    }

    /** Notes {@code fault} at {@code now} (seconds on any clock that only moves forward). */
    public Noted note(Fault fault, double now) {
        var key = fault.signature();
        var before = seen.get(key);
        int count = before == null ? 1 : before.count() + 1;
        boolean tell = before == null || now - before.told() >= QUIET;
        var next = new LinkedHashMap<>(seen);
        next.remove(key);
        next.put(key, new Seen(count, tell ? now : before.told()));
        while (next.size() > MAX) {
            next.remove(next.keySet().iterator().next());
        }
        return new Noted(new FaultLog(next), tell, count);
    }

    /** Whether a fault not told this time is still worth a line: its 2nd, 4th, 8th... time. */
    public static boolean loud(int count) {
        return count > 1 && Integer.bitCount(count) == 1;
    }
}
