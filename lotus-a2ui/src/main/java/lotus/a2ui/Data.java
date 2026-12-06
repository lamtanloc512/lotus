package lotus.a2ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

/**
 * A surface's data model, a JSON value read and written by path: {@code /a/b/0} (a JSON pointer, {@code ~1} for a
 * slash and {@code ~0} for a tilde in a key; a path without the leading slash reads the same). Pure.
 *
 * <p>Laws ({@code DataLawsTest}): {@code get(set(d, p, v), p)} is {@code v}; setting twice keeps the second;
 * setting what is there gives the same model back; {@code set} at {@code /} replaces the whole model.
 */
public final class Data {

    private Data() {
    }

    /** The empty model, an object with no member. */
    public static final Json EMPTY = new Json.Obj(java.util.Map.of());

    /** The value at {@code path} in {@code model}, if there is one. */
    public static Optional<Json> get(Json model, String path) {
        var at = model;
        for (var key : keys(path)) {
            var next = switch (at) {
                case Json.Obj o -> o.get(key).orElse(null);
                case Json.Arr a -> index(key).filter(i -> i < a.items().size()).map(a.items()::get).orElse(null);
                default -> null;
            };
            if (next == null) {
                return Optional.empty();
            }
            at = next;
        }
        return Optional.of(at);
    }

    /**
     * {@code model} with {@code value} at {@code path}: missing objects on the way are made, an array index one past
     * the end appends, and anything else in the way (a scalar, an index out of reach) becomes an object.
     */
    public static Json set(Json model, String path, Json value) {
        return set(model, keys(path), 0, value);
    }

    private static Json set(Json at, List<String> keys, int from, Json value) {
        if (from == keys.size()) {
            return value;
        }
        var key = keys.get(from);
        if (at instanceof Json.Arr a) {
            var i = index(key).filter(n -> n <= a.items().size());
            if (i.isPresent()) {
                var items = new ArrayList<>(a.items());
                var old = i.get() < items.size() ? items.get(i.get()) : EMPTY;
                var put = set(old, keys, from + 1, value);
                if (i.get() < items.size()) {
                    items.set(i.get(), put);
                } else {
                    items.add(put);
                }
                return new Json.Arr(items);
            }
        }
        var fields = at instanceof Json.Obj o ? new LinkedHashMap<>(o.fields()) : new LinkedHashMap<String, Json>();
        fields.put(key, set(fields.getOrDefault(key, EMPTY), keys, from + 1, value));
        return new Json.Obj(fields);
    }

    /**
     * {@code model} without the value at {@code path}: an object loses the member, an array the item; the empty
     * model for {@code /}, and the same model when nothing is there.
     */
    public static Json remove(Json model, String path) {
        var keys = keys(path);
        return keys.isEmpty() ? EMPTY : remove(model, keys, 0);
    }

    private static Json remove(Json at, List<String> keys, int from) {
        var key = keys.get(from);
        boolean last = from == keys.size() - 1;
        return switch (at) {
            case Json.Obj o when o.fields().containsKey(key) -> {
                var fields = new LinkedHashMap<>(o.fields());
                if (last) {
                    fields.remove(key);
                } else {
                    fields.put(key, remove(fields.get(key), keys, from + 1));
                }
                yield new Json.Obj(fields);
            }
            case Json.Arr a when index(key).filter(i -> i < a.items().size()).isPresent() -> {
                int i = index(key).orElseThrow();
                var items = new ArrayList<>(a.items());
                if (last) {
                    items.remove(i);
                } else {
                    items.set(i, remove(items.get(i), keys, from + 1));
                }
                yield new Json.Arr(items);
            }
            default -> at;
        };
    }

    /** The keys of {@code path}, escapes read; none for {@code /} or the empty path. */
    static List<String> keys(String path) {
        var p = path.startsWith("/") ? path.substring(1) : path;
        if (p.isEmpty()) {
            return List.of();
        }
        var out = new ArrayList<String>();
        for (var part : p.split("/", -1)) {
            out.add(part.replace("~1", "/").replace("~0", "~"));
        }
        return out;
    }

    /** The path of {@code keys}, escaped. */
    static String path(List<String> keys) {
        var out = new StringBuilder();
        for (var k : keys) {
            out.append('/').append(k.replace("~", "~0").replace("/", "~1"));
        }
        return out.isEmpty() ? "/" : out.toString();
    }

    /** {@code path} read inside {@code scope}: an absolute path as it is, a relative one under the scope. */
    public static String resolve(String scope, String path) {
        if (path.startsWith("/")) {
            return path;
        }
        var base = scope.endsWith("/") ? scope : scope + "/";
        return base + path;
    }

    private static Optional<Integer> index(String key) {
        if (key.isEmpty() || key.length() > 9 || !key.chars().allMatch(Character::isDigit)
                || (key.length() > 1 && key.charAt(0) == '0')) {
            return Optional.empty();
        }
        return Optional.of(Integer.parseInt(key));
    }
}
