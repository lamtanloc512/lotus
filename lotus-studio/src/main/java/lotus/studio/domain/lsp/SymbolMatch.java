package lotus.studio.domain.lsp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Symbols matched by a query, as the symbol pickers (⇧⌘O, ⌘T) narrow them. Pure.
 *
 * <p>Laws ({@code LspLawsTest}): a blank query keeps every symbol in order; every symbol kept
 * matches; one that starts with the query ranks before one that only contains it, which ranks
 * before one that only has its characters in order; ties keep the order given.
 */
public final class SymbolMatch {

  private SymbolMatch() {}

  /**
   * How well {@code name} matches {@code q}, both lower case: 0 when it starts with it, 1 when it
   * contains it, 2 when it has its characters in order, -1 when it does not match.
   */
  public static int tier(String name, String q) {
    return name.startsWith(q) ? 0 : name.contains(q) ? 1 : subsequence(name, q) ? 2 : -1;
  }

  /**
   * The symbols whose name matches {@code query}, best first by {@link #tier}, shorter names before
   * longer, then in the order given; at most {@code limit}. A blank {@code query} keeps every
   * symbol in the order given.
   */
  public static List<Lsp.Symbol> symbols(List<Lsp.Symbol> all, String query, int limit) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      return all.stream().limit(limit).toList();
    }
    record Hit(Lsp.Symbol symbol, int rank) {}
    var hits = new ArrayList<Hit>();
    for (var s : all) {
      int tier = tier(s.name().toLowerCase(Locale.ROOT), q);
      if (tier >= 0) {
        hits.add(new Hit(s, tier * 10_000 + Math.min(s.name().length(), 9_999)));
      }
    }
    hits.sort(Comparator.comparingInt(Hit::rank));
    return hits.stream().limit(limit).map(Hit::symbol).toList();
  }

  /** Whether {@code in} holds the characters of {@code q} in order. */
  public static boolean subsequence(String in, String q) {
    int j = 0;
    for (int i = 0; i < in.length() && j < q.length(); i++) {
      if (in.charAt(i) == q.charAt(j)) {
        j++;
      }
    }
    return j == q.length();
  }
}
