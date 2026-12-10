package lotus.studio.domain.files;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A small JSON reader, enough for a manifest: an object is a {@code Map} in the order written, an
 * array a {@code List}, a string a {@code String}, and a number, {@code true}, {@code false} or
 * {@code null} the {@link Literal} of its text. Pure.
 *
 * <p>Laws ({@code JsonLawsTest}): an object of string members, written as JSON, reads back as the
 * same members in the same order; text that is not one JSON value reads as nothing, never throws.
 */
public final class Json {

  private final String s;
  private int at;

  private Json(String s) {
    this.s = s;
  }

  /** A number, {@code true}, {@code false} or {@code null}, as written. Value type. */
  public record Literal(String text) {}

  /** The value {@code text} holds, or nothing when it is not one JSON value. */
  public static Optional<Object> parse(String text) {
    try {
      var r = new Json(text);
      r.blank();
      var v = r.value();
      r.blank();
      return r.at == r.s.length() ? Optional.of(v) : Optional.empty();
    } catch (IllegalArgumentException | IndexOutOfBoundsException | StackOverflowError e) {
      return Optional.empty();
    }
  }

  /** The object {@code text} holds, or nothing when it holds none. */
  @SuppressWarnings("unchecked")
  public static Optional<Map<String, Object>> object(String text) {
    return parse(text).filter(Map.class::isInstance).map(o -> (Map<String, Object>) o);
  }

  private Object value() {
    char c = s.charAt(at);
    return switch (c) {
      case '{' -> members();
      case '[' -> elements();
      case '"' -> string();
      default -> literal();
    };
  }

  private Map<String, Object> members() {
    at++;
    var out = new LinkedHashMap<String, Object>();
    blank();
    if (s.charAt(at) == '}') {
      at++;
      return Collections.unmodifiableMap(out);
    }
    while (true) {
      blank();
      var key = string();
      blank();
      expect(':');
      blank();
      out.putIfAbsent(key, value());
      blank();
      if (s.charAt(at) == ',') {
        at++;
        continue;
      }
      expect('}');
      return Collections.unmodifiableMap(out);
    }
  }

  private List<Object> elements() {
    at++;
    var out = new ArrayList<Object>();
    blank();
    if (s.charAt(at) == ']') {
      at++;
      return Collections.unmodifiableList(out);
    }
    while (true) {
      blank();
      out.add(value());
      blank();
      if (s.charAt(at) == ',') {
        at++;
        continue;
      }
      expect(']');
      return Collections.unmodifiableList(out);
    }
  }

  private String string() {
    expect('"');
    var out = new StringBuilder();
    while (true) {
      char c = s.charAt(at++);
      if (c == '"') {
        return out.toString();
      }
      if (c != '\\') {
        out.append(c);
        continue;
      }
      char e = s.charAt(at++);
      switch (e) {
        case 'n' -> out.append('\n');
        case 't' -> out.append('\t');
        case 'r' -> out.append('\r');
        case 'b' -> out.append('\b');
        case 'f' -> out.append('\f');
        case 'u' -> {
          out.append((char) Integer.parseInt(s.substring(at, at + 4), 16));
          at += 4;
        }
        default -> out.append(e);
      }
    }
  }

  private Literal literal() {
    int from = at;
    while (at < s.length() && "-+.0123456789eEtrufalsn".indexOf(s.charAt(at)) >= 0) {
      at++;
    }
    var text = s.substring(from, at);
    if (text.isEmpty()) {
      throw new IllegalArgumentException("no value at " + from);
    }
    return new Literal(text);
  }

  private void expect(char c) {
    if (s.charAt(at) != c) {
      throw new IllegalArgumentException("expected " + c + " at " + at);
    }
    at++;
  }

  private void blank() {
    while (at < s.length() && Character.isWhitespace(s.charAt(at))) {
      at++;
    }
  }
}
