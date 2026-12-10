package lotus.studio.domain.settings;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Settings one source sets, by key, laid over others: a project's {@code .lotuspad/settings.json}
 * over the user's. Only the settings kept per project ({@link #PER_PROJECT}) are held, each at a
 * value its setting allows. Value type.
 *
 * <p>A monoid ({@code LayerLawsTest}): {@link #EMPTY} is the identity of {@link #combine}, which is
 * associative; in {@code a.combine(b)} a key {@code b} sets wins. {@link #over} puts a layer's
 * values over some settings: every key it sets reads as it sets it, every other key as the settings
 * had it, and {@code a.combine(b).over(s)} is {@code b.over(a.over(s))}.
 *
 * @param values the value of each setting it sets, by key
 */
public record Layer(Map<String, String> values) {

  /**
   * The settings a project may set ({@link Setting#perProject}); the rest are the user's alone: the
   * sizes, the indent of new files, what a save does, autosave and what quitting keeps.
   */
  public static final Set<String> PER_PROJECT =
      SettingsCatalog.ALL.stream()
          .filter(Setting::perProject)
          .map(Setting::key)
          .collect(Collectors.toUnmodifiableSet());

  /** Sets nothing. */
  public static final Layer EMPTY = new Layer(Map.of());

  public Layer {
    var out = new TreeMap<String, String>();
    for (var e : values.entrySet()) {
      if (e.getKey() == null || e.getValue() == null || !PER_PROJECT.contains(e.getKey())) {
        continue;
      }
      SettingsCatalog.find(e.getKey())
          .ifPresent(s -> {
            var v = s.control().normal(e.getValue(), null);
            if (v != null) {
              out.put(s.key(), v);
            }
          });
    }
    values = Collections.unmodifiableMap(out);
  }

  /** The project's layer from its settings file as read: the settings it may set, the rest left. */
  public static Layer project(SettingsJson.Read read) {
    return new Layer(read.values());
  }

  /** This layer with {@code over} laid on it: a key both set takes {@code over}'s value. */
  public Layer combine(Layer over) {
    if (over.values.isEmpty()) {
      return this;
    }
    if (values.isEmpty()) {
      return over;
    }
    var out = new TreeMap<>(values);
    out.putAll(over.values);
    return new Layer(out);
  }

  /** {@code s} with every setting this layer sets at its value. */
  public Settings over(Settings s) {
    var next = s;
    for (var e : values.entrySet()) {
      next = SettingsCatalog.set(next, e.getKey(), e.getValue());
    }
    return next;
  }

  /** Whether it sets {@code key}. */
  public boolean sets(String key) {
    return values.containsKey(key);
  }
}
