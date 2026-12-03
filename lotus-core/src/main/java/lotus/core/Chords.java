package lotus.core;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Handler;
import lotus.api.Keystroke;
import lotus.api.Platform;

/**
 * Key bindings of several strokes ({@code mod-k mod-s}): what the strokes typed so far make of the bindings on the
 * path from the focused node up to the root. Pure; {@link Interaction} keeps the waiting strokes and the clock.
 *
 * <p>Bindings come grouped by box, deepest box first. Within the first box that has a binding for the typed
 * strokes, either as a whole or as the start of a longer one:
 * <ul>
 *   <li>a binding for exactly the typed strokes and none longer: {@link Fire};</li>
 *   <li>a longer binding starts with them: {@link Wait}, holding the binding for exactly the typed strokes (this
 *       box's, else an outer one's) that fires if no more keys come in {@link #REST} seconds, as Zed does;</li>
 *   <li>no box has either: {@link Miss}.</li>
 * </ul>
 * With only one-stroke bindings, {@code resolve} of a single stroke is {@code Fire} of the first binding that
 * matches it, the lookup {@link Interaction} always made.
 */
public final class Chords {

    private Chords() {
    }

    /** How long a binding that is also the start of a longer one waits for the next stroke, in seconds. */
    public static final double REST = 1.0;

    /**
     * The strokes waiting for more.
     *
     * @param typed the strokes typed so far, at least one
     * @param since when the last one came, on the clock
     * @param focus the focused node when the first came: a chord never outlives a change of focus
     */
    public record Pending(List<Keystroke> typed, double since, Optional<NodeId> focus) {
        public Pending {
            typed = List.copyOf(typed);
            if (typed.isEmpty()) {
                throw new IllegalArgumentException("a pending chord has at least one stroke");
            }
            Objects.requireNonNull(focus, "focus");
        }
    }

    /**
     * What typed strokes do.
     *
     * @param <M> the message type
     */
    public sealed interface Outcome<M> permits Fire, Wait, Miss {
    }

    /** The strokes are a whole binding: send its message. */
    public record Fire<M>(Handler.OnKey<M> binding) implements Outcome<M> {
        public Fire {
            Objects.requireNonNull(binding, "binding");
        }
    }

    /** The strokes start a longer binding; {@code now} is the binding for exactly these strokes, if there is one. */
    public record Wait<M>(Optional<Handler.OnKey<M>> now) implements Outcome<M> {
        public Wait {
            Objects.requireNonNull(now, "now");
        }
    }

    /** No binding starts with these strokes. */
    public record Miss<M>() implements Outcome<M> {
    }

    /**
     * What {@code typed} does with {@code groups} of bindings, deepest box first.
     *
     * @param groups   the bindings of each box on the path, deepest box first
     * @param typed    the strokes typed so far
     * @param platform whose {@code mod} the bindings are written for
     */
    public static <M> Outcome<M> resolve(List<List<Handler.OnKey<M>>> groups, List<Keystroke> typed, Platform platform) {
        for (var group : groups) {
            var exact = firstExact(List.of(group), typed, platform);
            boolean longer = group.stream().anyMatch(b -> startsWith(b.strokes(platform), typed));
            if (longer) {
                return new Wait<>(exact.or(() -> firstExact(groups, typed, platform)));
            }
            if (exact.isPresent()) {
                return new Fire<>(exact.get());
            }
        }
        return new Miss<>();
    }

    /** The first binding, deepest box first, whose strokes are exactly {@code typed}. */
    public static <M> Optional<Handler.OnKey<M>> firstExact(List<List<Handler.OnKey<M>>> groups, List<Keystroke> typed,
                                                           Platform platform) {
        for (var group : groups) {
            for (var b : group) {
                if (b.strokes(platform).equals(typed)) {
                    return Optional.of(b);
                }
            }
        }
        return Optional.empty();
    }

    /** {@code true} if {@code binding} has more strokes than {@code typed} and starts with them. */
    private static boolean startsWith(List<Keystroke> binding, List<Keystroke> typed) {
        return binding.size() > typed.size() && binding.subList(0, typed.size()).equals(typed);
    }

    /** {@code true} when {@code now} has been waiting for {@link #REST} seconds or more since {@code pending}. */
    public static boolean due(Pending pending, double now) {
        return now - pending.since() >= REST;
    }
}
