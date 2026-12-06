package lotus.agent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/**
 * How much of an account's usage limits a backend says is used, window by window: Claude Code's five-hour and weekly
 * windows, Codex's primary and secondary ones. Only what the backend reported, never worked out. Value.
 *
 * <p>Laws ({@code RateLimitsLawsTest}): {@link #merge} is associative and idempotent, and {@link #NONE} is its
 * identity on both sides for limits that name each window once (merging with it settles any others); the windows of a
 * merge are those of both, in the order first seen, and a window the later one names takes its share used from it.
 *
 * @param windows the windows, in the order the backend lists them
 */
public record RateLimits(List<Window> windows) {

    /** Nothing reported. */
    public static final RateLimits NONE = new RateLimits(List.of());

    public RateLimits {
        windows = List.copyOf(windows);
    }

    /**
     * A window of the limits.
     *
     * @param key      what the backend calls it, stable from one report to the next ({@code five_hour}, {@code primary})
     * @param label    what Lotuspad shows ({@code 5h}, {@code Week}); {@code ""} when the report did not say
     * @param used     the share used, from 0 to 1
     * @param resetsAt when the window starts again, in seconds since the epoch; 0 when the report did not say
     */
    public record Window(String key, String label, double used, long resetsAt) {
        public Window {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
            used = Double.isNaN(used) ? 0 : Math.clamp(used, 0, 1);
            resetsAt = Math.max(0, resetsAt);
        }
    }

    /** Whether no window was reported. */
    public boolean isEmpty() {
        return windows.isEmpty();
    }

    /**
     * These limits with {@code later}'s laid over them: a window {@code later} names takes its share used, and its
     * label and reset time where it says them; the others stay as they were. A backend may report only what changed,
     * and a window named twice reads as two reports, the later over the earlier.
     */
    public RateLimits merge(RateLimits later) {
        var byKey = new LinkedHashMap<String, Window>();
        for (var list : List.of(windows, later.windows)) {
            for (var w : list) {
                var was = byKey.get(w.key());
                byKey.put(w.key(), was == null ? w : new Window(w.key(), w.label().isEmpty() ? was.label() : w.label(),
                        w.used(), w.resetsAt() == 0 ? was.resetsAt() : w.resetsAt()));
            }
        }
        return new RateLimits(new ArrayList<>(byKey.values()));
    }

    /**
     * These limits as they stand at {@code now} (seconds since the epoch): a window that has started again since it was
     * reported is left out, since its share is no longer what was said.
     */
    public RateLimits current(long now) {
        return new RateLimits(windows.stream().filter(w -> w.resetsAt() == 0 || w.resetsAt() > now).toList());
    }

    /**
     * The limits of each backend as a file keeps them: a line a window, {@code backend  key  label  used  resetsAt}
     * separated by tabs, a backend's windows in their order. Law ({@code RateLimitsLawsTest}): {@link #parse} of it
     * gives back every backend that has a window.
     */
    public static String render(java.util.Map<String, RateLimits> byBackend) {
        var out = new StringBuilder();
        byBackend.forEach((backend, limits) -> limits.windows.forEach(w -> out.append(field(backend)).append('\t')
                .append(field(w.key())).append('\t').append(field(w.label())).append('\t').append(w.used()).append('\t')
                .append(w.resetsAt()).append('\n')));
        return out.toString();
    }

    /** The limits a file {@link #render}ed holds; a line it cannot read is passed over. */
    public static java.util.Map<String, RateLimits> parse(String text) {
        var windows = new LinkedHashMap<String, List<Window>>();
        for (var line : text.split("\n")) {
            var f = line.split("\t", -1);
            if (f.length != 5) {
                continue;
            }
            try {
                windows.computeIfAbsent(unfield(f[0]), b -> new ArrayList<>())
                        .add(new Window(unfield(f[1]), unfield(f[2]), Double.parseDouble(f[3]), Long.parseLong(f[4])));
            } catch (NumberFormatException e) {
                // a line cut short or edited by hand
            }
        }
        var out = new LinkedHashMap<String, RateLimits>();
        windows.forEach((b, list) -> out.put(b, new RateLimits(list)));
        return out;
    }

    private static String field(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String unfield(String s) {
        var b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                b.append(switch (e) {
                    case 't' -> '\t';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    default -> e;
                });
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    /** What a window of {@code minutes} is called: {@code 5h}, {@code Week}, {@code 3d}; {@code ""} for none. */
    public static String label(long minutes) {
        if (minutes <= 0) {
            return "";
        }
        if (minutes == 7 * 24 * 60) {
            return "Week";
        }
        if (minutes % (24 * 60) == 0) {
            return minutes / (24 * 60) + "d";
        }
        return minutes % 60 == 0 ? minutes / 60 + "h" : minutes + "m";
    }
}
