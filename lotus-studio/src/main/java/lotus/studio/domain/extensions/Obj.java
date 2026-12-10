package lotus.studio.domain.extensions;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.studio.domain.files.Json;

/**
 * A JSON object read by {@link Json}, with its members asked for by kind: what manifests, the index
 * and the registry's answers are read through. Value type; pure.
 *
 * @param fields the members, in the order written
 */
record Obj(Map<String, Object> fields) {

  Obj {
    Objects.requireNonNull(fields, "fields");
  }

  /** The object {@code text} holds, or nothing when it holds none. */
  static Optional<Obj> parse(String text) {
    return text == null ? Optional.empty() : Json.object(text).map(Obj::new);
  }

  /** {@code value} as an object, when it is one. */
  @SuppressWarnings("unchecked")
  static Optional<Obj> of(Object value) {
    return value instanceof Map<?, ?> m
        ? Optional.of(new Obj((Map<String, Object>) m))
        : Optional.empty();
  }

  /**
   * A scalar member as text: a string as it is, a number, {@code true} or {@code false} as written.
   * Empty for a missing key, {@code null}, an array or an object.
   */
  Optional<String> text(String key) {
    return switch (fields.get(key)) {
      case String s -> Optional.of(s);
      case Json.Literal(var t) when !t.equals("null") -> Optional.of(t);
      case null, default -> Optional.empty();
    };
  }

  /** The elements of the array member {@code key}, or none when it is not an array. */
  List<Object> array(String key) {
    return fields.get(key) instanceof List<?> l ? List.copyOf(l) : List.of();
  }

  /** The object member {@code key}, when it is one. */
  Optional<Obj> object(String key) {
    return of(fields.get(key));
  }
}
