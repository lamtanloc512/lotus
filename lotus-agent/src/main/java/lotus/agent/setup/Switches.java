package lotus.agent.setup;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import lotus.agent.Json;

/**
 * A layer of switches: for some items, whether each target uses them. The global layer lives in
 * {@code ~/.lotuspad/setup.json}, a project's in its {@code .lotuspad/setup.json}; an item no layer names is on. A
 * value; reading and writing are pure.
 *
 * <p>Laws ({@code SwitchesLawsTest}): {@link #combine} is associative and {@link #EMPTY} is its identity (a monoid);
 * in {@code a.combine(b)} what {@code b} says of an item and a target wins, and what it does not say is {@code a}'s;
 * {@code parse(render(s))} is {@code s}.
 *
 * @param map what each named item is for each target it names; no item maps to nothing
 */
public record Switches(Map<Item, Map<Target, Boolean>> map) {

    /** Says nothing: every item as the layers under it have it. */
    public static final Switches EMPTY = new Switches(Map.of());

    /** The file a layer is kept in, in {@code ~/.lotuspad} or a project's {@code .lotuspad}. */
    public static final String FILE = "setup.json";

    public Switches {
        var copy = new LinkedHashMap<Item, Map<Target, Boolean>>();
        map.forEach((item, targets) -> {
            Objects.requireNonNull(item, "item");
            if (!targets.isEmpty()) {
                copy.put(item, Map.copyOf(targets));
            }
        });
        map = Map.copyOf(copy);
    }

    /** {@code that} laid over this: per item and target, {@code that}'s switch where it has one, else this one's. */
    public Switches combine(Switches that) {
        if (that.map.isEmpty()) {
            return this;
        }
        if (map.isEmpty()) {
            return that;
        }
        var out = new LinkedHashMap<Item, Map<Target, Boolean>>();
        map.forEach((item, targets) -> out.put(item, new EnumMap<>(targets)));
        that.map.forEach((item, targets) -> {
            var merged = out.containsKey(item) ? new EnumMap<>(out.get(item)) : new EnumMap<Target, Boolean>(Target.class);
            merged.putAll(targets);
            out.put(item, merged);
        });
        return new Switches(out);
    }

    /** The layers in order, each over the ones before it. */
    public static Switches of(List<Switches> layers) {
        var out = EMPTY;
        for (var l : layers) {
            out = out.combine(l);
        }
        return out;
    }

    /** What this layer says of {@code item} for {@code target}, if it says anything. */
    public Optional<Boolean> get(Item item, Target target) {
        return Optional.ofNullable(map.getOrDefault(item, Map.of()).get(target));
    }

    /** Whether {@code target} uses {@code item}: what this says, else on. */
    public boolean on(Item item, Target target) {
        return get(item, target).orElse(true);
    }

    /** This with {@code item} set {@code on} for {@code target}, or for every target when it is empty. */
    public Switches set(Item item, Optional<Target> target, boolean on) {
        var targets = new EnumMap<Target, Boolean>(Target.class);
        targets.putAll(map.getOrDefault(item, Map.of()));
        if (target.isPresent()) {
            targets.put(target.get(), on);
        } else {
            for (var t : Target.values()) {
                targets.put(t, on);
            }
        }
        var out = new LinkedHashMap<>(map);
        out.put(item, targets);
        return new Switches(out);
    }

    /** This without a switch for {@code item} and {@code target} (every target when empty), so it inherits again. */
    public Switches clear(Item item, Optional<Target> target) {
        var out = new LinkedHashMap<>(map);
        if (target.isEmpty()) {
            out.remove(item);
        } else if (map.containsKey(item)) {
            var targets = new EnumMap<Target, Boolean>(Target.class);
            targets.putAll(map.get(item));
            targets.remove(target.get());
            out.put(item, targets);
        }
        return new Switches(out);
    }

    /** This without any switch for an item {@code keep} rejects: what a deleted item leaves. */
    public Switches only(java.util.function.Predicate<Item> keep) {
        var out = new LinkedHashMap<Item, Map<Target, Boolean>>();
        map.forEach((item, targets) -> {
            if (keep.test(item)) {
                out.put(item, targets);
            }
        });
        return new Switches(out);
    }

    /** The file's text, items by key, targets in order; {@link #parse} reads it back. */
    public String render() {
        var items = new TreeMap<String, Json>();
        map.forEach((item, targets) -> {
            var fields = new LinkedHashMap<String, Json>();
            targets.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                    .forEach(e -> fields.put(e.getKey().key(), new Json.Bool(e.getValue())));
            items.put(item.key(), new Json.Obj(fields));
        });
        return new Json.Obj(Map.of("switches", new Json.Obj(items))).render() + "\n";
    }

    /**
     * The layer {@code text} holds: {@code {"switches": {"skill:review": {"codex": false}}}}; {@code "all"} sets every
     * target before the others are read. What cannot be read is left out; a text that is not a JSON object is empty.
     */
    public static Switches parse(String text) {
        var root = text == null ? Optional.<Json.Obj>empty() : Json.object(text);
        var out = new LinkedHashMap<Item, Map<Target, Boolean>>();
        var switches = root.flatMap(o -> o.get("switches")).orElse(null);
        if (!(switches instanceof Json.Obj items)) {
            return EMPTY;
        }
        items.fields().forEach((key, value) -> Item.parse(key).ifPresent(item -> {
            if (value instanceof Json.Obj o) {
                var targets = new EnumMap<Target, Boolean>(Target.class);
                if (o.get("all").orElse(null) instanceof Json.Bool(var all)) {
                    for (var t : Target.values()) {
                        targets.put(t, all);
                    }
                }
                o.fields().forEach((name, on) -> Target.named(name).ifPresent(t -> {
                    if (on instanceof Json.Bool(var b)) {
                        targets.put(t, b);
                    }
                }));
                out.put(item, targets);
            }
        }));
        return new Switches(out);
    }
}
