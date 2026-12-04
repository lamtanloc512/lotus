package lotus.pad;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The values of the settings in {@link SettingsCatalog} that have no field of their own in {@link Prefs}, by key: what
 * the user set, and what the open project's settings file sets over it. A key set in neither has the catalog's
 * default. Value type.
 *
 * <p>Laws ({@code SettingsCatalogLawsTest}): a value is always one the setting allows ({@link Setting#normal}); the
 * project's value wins over the user's, the user's over the default; setting a key to its default forgets it.
 *
 * @param user    what the user set, kept in the settings file
 * @param project what the open project's {@code .lotuspad/settings.json} sets; never written back
 */
record Options(Map<String, String> user, Map<String, String> project) {

    static final Options NONE = new Options(Map.of(), Map.of());

    Options {
        user = clean(user, false);
        project = clean(project, true);
    }

    /** {@code values} of known settings made allowed; a default is kept only when {@code defaults}. */
    private static Map<String, String> clean(Map<String, String> values, boolean defaults) {
        var out = new TreeMap<String, String>();
        for (var e : values.entrySet()) {
            SettingsCatalog.find(e.getKey()).filter(s -> !s.typed()).ifPresent(s -> {
                var v = s.normal(e.getValue());
                if (defaults || !v.equals(s.fallback())) {
                    out.put(s.key(), v);
                }
            });
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    /** The value of {@code key}: the project's, else the user's, else the catalog's default. */
    String text(String key) {
        var p = project.get(key);
        if (p != null) {
            return p;
        }
        var u = user.get(key);
        if (u != null) {
            return u;
        }
        return SettingsCatalog.find(key).map(Setting::fallback).orElseThrow(() ->
                new IllegalArgumentException("no setting " + key));
    }

    boolean bool(String key) {
        return Boolean.parseBoolean(text(key));
    }

    int integer(String key) {
        return Integer.parseInt(text(key));
    }

    float number(String key) {
        return Float.parseFloat(text(key));
    }

    /** {@code key}'s value read as a constant of {@code type}, matched without case and with {@code _} for spaces. */
    <E extends Enum<E>> E choice(String key, Class<E> type) {
        var v = text(key);
        for (var e : type.getEnumConstants()) {
            if (e.name().equalsIgnoreCase(v)) {
                return e;
            }
        }
        throw new IllegalStateException(key + " is " + v + ", not a " + type.getSimpleName());
    }

    /** These options with the user's {@code key} set to {@code value}, made one the setting allows. */
    Options with(String key, String value) {
        var next = new LinkedHashMap<>(user);
        next.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value"));
        return new Options(next, project);
    }

    /** These options with {@code values} as the project's. */
    Options project(Map<String, String> values) {
        return new Options(user, values);
    }

    /** Whether the project's settings set {@code key}. */
    boolean fromProject(String key) {
        return project.containsKey(key);
    }
}
