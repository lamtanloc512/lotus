package lotus.studio.domain.tasks;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The names of a {@code package.json}'s scripts, in the order the file gives them, read by a small
 * JSON reader that keeps nothing but those names. Pure.
 *
 * <p>Law ({@code TaskRulesTest}): a JSON object whose {@code scripts} member is an object of
 * strings gives that object's names back, in order; text that is not a JSON object gives none.
 */
public final class PackageScripts {

  private final String s;
  private int at;

  private PackageScripts(String s) {
    this.s = s;
  }

  /** The names of {@code json}'s top {@code scripts} object, or none when it has none. */
  public static List<String> names(String json) {
    try {
      var r = new PackageScripts(json);
      r.blank();
      var names = r.top();
      r.blank();
      return r.at == r.s.length() ? names.orElse(List.of()) : List.of();
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      return List.of();
    }
  }

  private Optional<List<String>> top() {
    expect('{');
    Optional<List<String>> scripts = Optional.empty();
    blank();
    if (peek() == '}') {
      at++;
      return scripts;
    }
    while (true) {
      blank();
      var key = string();
      blank();
      expect(':');
      blank();
      if (key.equals("scripts") && peek() == '{') {
        scripts = Optional.of(keys());
      } else {
        value();
      }
      blank();
      if (peek() == ',') {
        at++;
        continue;
      }
      expect('}');
      return scripts;
    }
  }

  private List<String> keys() {
    var out = new ArrayList<String>();
    expect('{');
    blank();
    if (peek() == '}') {
      at++;
      return List.copyOf(out);
    }
    while (true) {
      blank();
      out.add(string());
      blank();
      expect(':');
      blank();
      value();
      blank();
      if (peek() == ',') {
        at++;
        continue;
      }
      expect('}');
      return List.copyOf(out);
    }
  }

  private void value() {
    char c = peek();
    switch (c) {
      case '{' -> keys();
      case '[' -> {
        at++;
        blank();
        if (peek() == ']') {
          at++;
          return;
        }
        while (true) {
          blank();
          value();
          blank();
          if (peek() == ',') {
            at++;
            continue;
          }
          expect(']');
          return;
        }
      }
      case '"' -> string();
      default -> {
        int from = at;
        while (at < s.length() && "{}[],: \t\r\n\"".indexOf(s.charAt(at)) < 0) {
          at++;
        }
        if (at == from) {
          throw new IllegalArgumentException("a value at " + from);
        }
      }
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

  private void blank() {
    while (at < s.length() && Character.isWhitespace(s.charAt(at))) {
      at++;
    }
  }

  private char peek() {
    return s.charAt(at);
  }

  private void expect(char c) {
    if (s.charAt(at) != c) {
      throw new IllegalArgumentException("'" + c + "' at " + at);
    }
    at++;
  }
}
