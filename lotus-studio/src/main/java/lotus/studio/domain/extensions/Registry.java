package lotus.studio.domain.extensions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lotus.api.Result;

/**
 * What the Open VSX registry answers, read: a search's listings and a package's SHA-256. Pure.
 *
 * <p>Laws ({@code RegistryLawsTest}): reading never throws, whatever the text; a listing written as
 * the registry writes it reads back as itself; a deprecated entry or one without a valid namespace,
 * name or version is left out and the rest are kept in order; the digest of a text holding one
 * SHA-256 in any case is that SHA-256 in lower case.
 */
public final class Registry {

  private Registry() {}

  /** How many results one search asks for. */
  public static final int PAGE = 30;

  private static final Pattern HEX = Pattern.compile("(?i)\\b([0-9a-f]{64})\\b");

  /** The listings a search answered, in its order. */
  public static Result<List<Listing>> listings(String json) {
    var root = Obj.parse(json);
    if (root.isEmpty()) {
      return Result.err("Open VSX did not answer with a list of extensions");
    }
    var out = new ArrayList<Listing>();
    for (var item : root.get().array("extensions")) {
      var o = Obj.of(item);
      if (o.isEmpty() || "true".equals(o.get().text("deprecated").orElse("false"))) {
        continue;
      }
      listing(o.get()).ifPresent(out::add);
    }
    return Result.ok(List.copyOf(out));
  }

  private static Optional<Listing> listing(Obj o) {
    try {
      var version = Semver.parse(o.text("version").orElse("")).orElseThrow();
      var name = o.text("name").orElse("");
      long downloads;
      try {
        downloads = Math.max(0, Long.parseLong(o.text("downloadCount").orElse("0")));
      } catch (NumberFormatException e) {
        downloads = 0;
      }
      return Optional.of(
          new Listing(
              o.text("namespace").orElse(""),
              name,
              o.text("displayName").filter(s -> !s.isBlank()).orElse(name).strip(),
              o.text("description").orElse("").strip(),
              version,
              downloads));
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  /**
   * The SHA-256 a {@code .sha256} file names: its first run of 64 hexadecimal digits, in lower
   * case.
   */
  public static Optional<String> digest(String text) {
    if (text == null) {
      return Optional.empty();
    }
    var m = HEX.matcher(text);
    return m.find() ? Optional.of(m.group(1).toLowerCase(Locale.ROOT)) : Optional.empty();
  }

  /** {@code count} as people read it: {@code 812}, {@code 4.2K}, {@code 31M}. */
  public static String count(long count) {
    if (count < 1000) {
      return Long.toString(count);
    }
    if (count < 1_000_000) {
      return compact(count / 1000.0, "K");
    }
    return compact(count / 1_000_000.0, "M");
  }

  private static String compact(double value, String unit) {
    return (value < 10
            ? String.format(Locale.ROOT, "%.1f", value).replace(".0", "")
            : String.valueOf(Math.round(value)))
        + unit;
  }
}
