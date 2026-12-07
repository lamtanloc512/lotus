package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * How Lotuspad asks the language servers, and how it treats one that stops: data and pure functions, which
 * {@link LspClients} follows.
 *
 * <p>A question the pointer or the caret asks by itself (a hover, a command-hover's probe, the other uses of a name,
 * a signature, completions) is {@link Mode#PASSIVE}: quiet whatever happens, superseded by the next question of its
 * kind (the one before is cancelled, which the server hears as {@code $/cancelRequest}), so at most one of each kind
 * is in flight per server however busy it is. A question the user asked for (a definition, references, a rename) is
 * {@link Mode#EXPLICIT}: it waits longer, the status bar says what it waits for, and Escape cancels it.
 */
final class LspPolicy {

    private LspPolicy() {
    }

    /** Whether the user asked, or the pointer and the caret did. */
    enum Mode {
        PASSIVE, EXPLICIT
    }

    /** What a question is, which decides how it is asked. */
    enum Kind {
        HOVER(Mode.PASSIVE, ""),
        LINK(Mode.PASSIVE, ""),
        HIGHLIGHTS(Mode.PASSIVE, ""),
        SIGNATURE(Mode.PASSIVE, ""),
        COMPLETION(Mode.PASSIVE, ""),
        RESOLVE(Mode.PASSIVE, ""),
        DEFINITION(Mode.EXPLICIT, "Looking for the definition\u2026"),
        DECLARATION(Mode.EXPLICIT, "Looking for the declaration\u2026"),
        IMPLEMENTATION(Mode.EXPLICIT, "Looking for the implementation\u2026"),
        TYPE_DEFINITION(Mode.EXPLICIT, "Looking for the type definition\u2026"),
        REFERENCES(Mode.EXPLICIT, "Finding references\u2026"),
        CALLS(Mode.EXPLICIT, "Finding calls\u2026"),
        SYMBOLS(Mode.EXPLICIT, ""),
        HINTS(Mode.EXPLICIT, ""),
        TOKENS(Mode.EXPLICIT, ""),
        FORMAT(Mode.EXPLICIT, ""),
        RENAME(Mode.EXPLICIT, ""),
        ACTIONS(Mode.EXPLICIT, "Looking for quick fixes\u2026"),
        COMMAND(Mode.EXPLICIT, "");

        private final Mode mode;
        private final String progress;

        Kind(Mode mode, String progress) {
            this.mode = mode;
            this.progress = progress;
        }

        Mode mode() {
            return mode;
        }

        /** What the status bar says while the question waits; empty for a passive one, or one that is quick. */
        String progress() {
            return progress;
        }

        boolean passive() {
            return mode == Mode.PASSIVE;
        }
    }

    /** How long a passive question waits before it is given up (and cancelled at the server). */
    static final Duration PASSIVE_BUDGET = Duration.ofSeconds(10);

    /** How long a question the user asked for waits, unless cancelled with Escape. */
    static final Duration EXPLICIT_BUDGET = Duration.ofSeconds(60);

    /** What a cancelled question answers: superseded by a newer one, or cancelled with Escape. Never shown. */
    static final String CANCELLED = "Cancelled";

    /** Whether {@code notice} is a question's progress in the status bar, which Escape cancels. */
    static boolean waiting(String notice) {
        if (notice.isEmpty()) {
            return false;
        }
        for (var k : Kind.values()) {
            if (k.progress().equals(notice)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The questions in flight to one server: at most one of each kind, by the number it was asked under.
     *
     * @param open the number of the question of each kind still waiting
     */
    record Flights(Map<Kind, Long> open) {

        static final Flights NONE = new Flights(Map.of());

        Flights {
            open = open.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(open));
        }

        /** Question {@code id} of {@code kind} is asked: it takes its kind's place, and the one it supersedes is to be cancelled. */
        Admitted admit(Kind kind, long id) {
            var next = new EnumMap<Kind, Long>(Kind.class);
            next.putAll(open);
            var before = next.put(kind, id);
            return new Admitted(new Flights(next), Optional.ofNullable(before));
        }

        /** Question {@code id} of {@code kind} ended; a newer one of its kind stays. */
        Flights done(Kind kind, long id) {
            if (!Objects.equals(open.get(kind), id)) {
                return this;
            }
            var next = new EnumMap<Kind, Long>(Kind.class);
            next.putAll(open);
            next.remove(kind);
            return new Flights(next);
        }

        /** Whether question {@code id} still holds its kind's place: no newer one superseded it. */
        boolean holds(Kind kind, long id) {
            return Objects.equals(open.get(kind), id);
        }

        /** How many passive questions are in flight. */
        int passive() {
            return (int) open.keySet().stream().filter(Kind::passive).count();
        }

        /** The numbers of the questions the user asked for that are still waiting: what Escape cancels. */
        List<Long> explicit() {
            var out = new ArrayList<Long>();
            open.forEach((k, id) -> {
                if (!k.passive()) {
                    out.add(id);
                }
            });
            return out;
        }
    }

    /** A question admitted: the flights with it, and the number of the question it supersedes, if one was waiting. */
    record Admitted(Flights flights, Optional<Long> superseded) {
    }

    /** Why a question got no answer. */
    enum Failure {
        /** It waited its whole budget. */
        TIMEOUT,
        /** The server had not started when the budget ran out. */
        NOT_STARTED,
        /** The server stopped while it waited, or before. */
        STOPPED
    }

    /**
     * What the user reads when a question to {@code server} got no answer for {@code why} after {@code waited}: a server
     * still loading its project says so instead of a timeout.
     */
    static String failure(String server, boolean loading, Failure why, Duration waited) {
        return switch (why) {
            case TIMEOUT, NOT_STARTED -> loading ? server + " is still loading the project"
                    : server + " did not answer in " + Math.max(1, waited.toSeconds()) + " s";
            case STOPPED -> server + " stopped";
        };
    }

    /** How long a question of {@code kind} waits. */
    static Duration budget(Kind kind) {
        return kind.passive() ? PASSIVE_BUDGET : EXPLICIT_BUDGET;
    }

    /**
     * When a server that stopped by itself is started again: after the {@code n}th stop in a row it waits
     * {@code delays[n - 1]}, and after more stops than there are delays it is left stopped until the user restarts the
     * servers. A server that ran at least {@code stable} before it stopped starts the count again.
     */
    record Restarts(List<Duration> delays, Duration stable) {

        static final Restarts DEFAULT = new Restarts(List.of(Duration.ofSeconds(1), Duration.ofSeconds(5),
                Duration.ofSeconds(30)), Duration.ofMinutes(2));

        Restarts {
            delays = List.copyOf(delays);
            Objects.requireNonNull(stable, "stable");
        }

        /** The stops in a row after one more, by a server that had stopped {@code before} times in a row and then ran {@code uptime}. */
        int count(int before, Duration uptime) {
            return uptime.compareTo(stable) >= 0 ? 1 : before + 1;
        }

        /** How long to wait before starting the server again after its {@code stops}th stop in a row; none: leave it stopped. */
        Optional<Duration> delay(int stops) {
            return stops >= 1 && stops <= delays.size() ? Optional.of(delays.get(stops - 1)) : Optional.empty();
        }
    }
}
