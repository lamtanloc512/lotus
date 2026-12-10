package lotus.parity;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The known differences between Lotuspad and Studio, one per line as {@code <region> <look>:
 * <reason>}; {@code #} starts a comment. The list only shrinks: a listed region that differs
 * passes, an unlisted one that differs fails, and a listed one that now matches fails until its
 * line is removed. Value type.
 */
record Allowlist(Map<String, String> reasons) {

  Allowlist {
    reasons = Map.copyOf(reasons);
  }

  /** The list in {@code text}; a line that is not {@code <region> <look>: <reason>} is refused. */
  static Allowlist parse(String text) {
    var reasons = new LinkedHashMap<String, String>();
    int n = 0;
    for (var raw : text.split("\n", -1)) {
      n++;
      var line = raw.strip();
      if (line.isEmpty() || line.startsWith("#")) {
        continue;
      }
      int colon = line.indexOf(':');
      var head = colon < 0 ? new String[0] : line.substring(0, colon).strip().split("\\s+");
      var reason = colon < 0 ? "" : line.substring(colon + 1).strip();
      if (head.length != 2 || reason.isEmpty()) {
        throw new IllegalArgumentException(
            "line " + n + ": want <region> <look>: <reason>, got " + raw);
      }
      if (reasons.put(key(head[0], head[1]), reason) != null) {
        throw new IllegalArgumentException("line " + n + ": " + head[0] + " " + head[1] + " twice");
      }
    }
    return new Allowlist(reasons);
  }

  /** Why {@code region} in {@code look} may differ, if it is listed. */
  Optional<String> reason(String region, String look) {
    return Optional.ofNullable(reasons.get(key(region, look)));
  }

  private static String key(String region, String look) {
    return region + " " + look;
  }
}
