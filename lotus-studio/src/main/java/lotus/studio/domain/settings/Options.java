package lotus.studio.domain.settings;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The values of the settings in {@link SettingsCatalog} that have no field of their own in {@link
 * Settings}, by key; a key not held has the catalog's default. Value type.
 *
 * <p>Laws ({@code OptionsLawsTest}): a value held is always one its setting allows and never its
 * default, so setting a key to its default forgets it; {@code with(k, v).text(k)} is {@code v} made
 * one the setting allows; {@code with} one key leaves every other key's value.
 *
 * @param values the values set, each differing from its default
 */
public record Options(Map<String, String> values) {

  /** Every value at its default. */
  public static final Options NONE = new Options(Map.of());

  public Options {
    var out = new TreeMap<String, String>();
    for (var e : values.entrySet()) {
      if (e.getKey() == null || e.getValue() == null) {
        continue;
      }
      SettingsCatalog.find(e.getKey())
          .ifPresent(s -> {
            var v = s.control().normal(e.getValue(), s.fallback());
            if (!v.equals(s.fallback())) {
              out.put(s.key(), v);
            }
          });
    }
    values = Collections.unmodifiableMap(out);
  }

  /** The value of {@code key}, its default when not set. */
  public String text(String key) {
    var v = values.get(key);
    if (v != null) {
      return v;
    }
    return SettingsCatalog.find(key)
        .map(Setting::fallback)
        .orElseThrow(() -> new IllegalArgumentException("no setting " + key));
  }

  /** {@code key}'s value as a switch. */
  public boolean bool(String key) {
    return Boolean.parseBoolean(text(key));
  }

  /** {@code key}'s value as a whole number. */
  public int integer(String key) {
    return Integer.parseInt(text(key));
  }

  /** {@code key}'s value as a number with a fraction. */
  public float number(String key) {
    return Float.parseFloat(text(key));
  }

  /** These options with {@code key} at {@code value}, made one its setting allows. */
  public Options with(String key, String value) {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(value, "value");
    var next = new TreeMap<>(values);
    next.put(key, value);
    return new Options(next);
  }
}
