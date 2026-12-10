package lotus.studio.domain.workspace;

/**
 * Text kept on one line: a backslash, a line feed and a carriage return written as {@code \\},
 * {@code \n} and {@code \r}. Law: {@code unescape(escape(s))} is {@code s}, and {@code escape(s)}
 * holds no line break. Pure functions.
 */
final class Lines {

  private Lines() {}

  static String escape(String s) {
    var out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        default -> out.append(c);
      }
    }
    return out.toString();
  }

  static String unescape(String s) {
    var out = new StringBuilder(s.length());
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == '\\' && i + 1 < s.length()) {
        char n = s.charAt(++i);
        out.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n);
      } else {
        out.append(c);
      }
    }
    return out.toString();
  }
}
