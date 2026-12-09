package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Go to File's matching: a file matches when its relative path holds the typed letters in order,
 * ignoring case; matches rank by where the letters stand in the file's name, then by the length of
 * the path. Pure functions.
 *
 * <p>Laws ({@code FuzzyLawsTest}): a file matches exactly when its relative path holds the query's
 * letters in order, ignoring case; a file whose name is the query ranks first; upper and lower case
 * rank the same; narrowing the matches of a query by a longer query that starts with it gives what
 * matching the whole index gives; the marks lie in the name, in order, apart, and spell the query
 * when the name holds its letters.
 */
public final class Fuzzy {

  private Fuzzy() {}

  /** How a file's name holds the query, best first. */
  enum Tier {
    /** The name is the query. */
    NAME,
    /** The name starts with it. */
    START,
    /** The name contains it whole. */
    WITHIN,
    /** The name holds its letters in order. */
    LETTERS,
    /** Only the path does, across its folders. */
    PATH
  }

  /**
   * A run of marked characters in a name, {@code from} inclusive, {@code to} exclusive. Value type.
   */
  public record Span(int from, int to) {}

  /** {@code typed} as it is matched: without spaces at its ends, in lower case. */
  public static String query(String typed) {
    return typed.strip().toLowerCase(Locale.ROOT);
  }

  /** Whether {@code file} matches {@code q}, a {@link #query}. */
  public static boolean matches(FileIndex.File file, String q) {
    return letters(file.lower(), 0, q);
  }

  /**
   * The files of {@code from} that match {@code q}, in the order given. Given the matches of a
   * query {@code q} starts with, it gives the matches of {@code q} in the whole index.
   */
  public static List<FileIndex.File> filter(List<FileIndex.File> from, String q) {
    if (q.isEmpty()) {
      return from;
    }
    var out = new ArrayList<FileIndex.File>();
    for (var f : from) {
      if (matches(f, q)) {
        out.add(f);
      }
    }
    return List.copyOf(out);
  }

  /** The best {@code limit} of {@code matched} for {@code q}, best first; ties keep their order. */
  public static List<Path> ranked(List<FileIndex.File> matched, String q, int limit) {
    record Hit(Path path, int rank) {}
    var hits = new ArrayList<Hit>(matched.size());
    for (var f : matched) {
      hits.add(
          new Hit(f.path(), tier(f, q).ordinal() * 10_000 + Math.min(f.lower().length(), 9_999)));
    }
    hits.sort(Comparator.comparingInt(Hit::rank));
    var out = new ArrayList<Path>(Math.min(limit, hits.size()));
    for (int i = 0; i < hits.size() && i < limit; i++) {
      out.add(hits.get(i).path());
    }
    return List.copyOf(out);
  }

  /** How {@code file}'s name holds {@code q}, a {@link #query} the file matches. */
  static Tier tier(FileIndex.File file, String q) {
    var lower = file.lower();
    int at = file.name();
    if (lower.length() - at == q.length() && lower.startsWith(q, at)) {
      return Tier.NAME;
    }
    if (lower.startsWith(q, at)) {
      return Tier.START;
    }
    if (lower.indexOf(q, at) >= 0) {
      return Tier.WITHIN;
    }
    return letters(lower, at, q) ? Tier.LETTERS : Tier.PATH;
  }

  /** Whether {@code in} from {@code from} holds the characters of {@code q} in order. */
  private static boolean letters(String in, int from, String q) {
    int j = 0;
    for (int i = from; i < in.length() && j < q.length(); i++) {
      if (in.charAt(i) == q.charAt(j)) {
        j++;
      }
    }
    return j == q.length();
  }

  /**
   * Where {@code typed} is found in {@code name}, ignoring case: the one place it stands whole,
   * else each of its characters in order, earliest first; nothing when the name holds neither (the
   * match is in the folders).
   */
  public static List<Span> marks(String name, String typed) {
    var q = query(typed);
    var n = name.toLowerCase(Locale.ROOT);
    if (q.isEmpty() || n.length() != name.length()) {
      return List.of();
    }
    int whole = n.indexOf(q);
    if (whole >= 0) {
      return List.of(new Span(whole, whole + q.length()));
    }
    var spans = new ArrayList<Span>();
    int j = 0;
    for (int i = 0; i < n.length() && j < q.length(); i++) {
      if (n.charAt(i) == q.charAt(j)) {
        j++;
        if (!spans.isEmpty() && spans.getLast().to() == i) {
          spans.set(spans.size() - 1, new Span(spans.getLast().from(), i + 1));
        } else {
          spans.add(new Span(i, i + 1));
        }
      }
    }
    return j == q.length() ? List.copyOf(spans) : List.of();
  }
}
