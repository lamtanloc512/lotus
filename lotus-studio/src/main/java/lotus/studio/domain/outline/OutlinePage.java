package lotus.studio.domain.outline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import lotus.studio.domain.lsp.Lsp;

/**
 * The sidebar's Outline page: whether it is the page shown, the symbols folded on it, and the
 * search filtering it. The symbols themselves are the shown file's outline, which the language
 * servers give. Value type.
 *
 * @param shown whether the sidebar shows this page
 * @param collapsed the symbols folded, by their {@link #key}
 * @param query the filter in the page's search field (blank shows everything, folds included)
 */
public record OutlinePage(boolean shown, Set<String> collapsed, String query) {

  /** Not shown, nothing folded, no filter. */
  public static final OutlinePage NONE = new OutlinePage(false, Set.of(), "");

  public OutlinePage {
    collapsed = Set.copyOf(collapsed);
    Objects.requireNonNull(query, "query");
  }

  public OutlinePage shown(boolean s) {
    return s == shown ? this : new OutlinePage(s, collapsed, query);
  }

  public OutlinePage collapsed(Set<String> c) {
    return new OutlinePage(shown, c, query);
  }

  public OutlinePage query(String q) {
    return q.equals(query) ? this : new OutlinePage(shown, collapsed, q);
  }

  /**
   * A row of the page.
   *
   * @param symbol the symbol
   * @param key its {@link #key}
   * @param parent whether it holds other symbols
   * @param open whether those show (a symbol that holds none is open)
   */
  public record Row(Lsp.Symbol symbol, String key, boolean parent, boolean open) {}

  /**
   * What folds and unfolds the symbol at {@code index} of {@code symbols} (a document's symbols in
   * order, a child deeper than its parent): the names of the symbols that hold it, outermost first,
   * then its own, so a symbol keeps its fold while the text around it changes.
   */
  public static String key(List<Lsp.Symbol> symbols, int index) {
    var path = new ArrayList<String>();
    int depth = symbols.get(index).depth();
    path.add(symbols.get(index).name());
    for (int i = index - 1; i >= 0 && depth > 0; i--) {
      if (symbols.get(i).depth() < depth) {
        depth = symbols.get(i).depth();
        path.addFirst(symbols.get(i).name());
      }
    }
    return String.join("\u0000", path);
  }

  /**
   * The rows of {@code symbols} while {@code query} filters the page: the symbols whose name holds
   * it (case-insensitive, whole words not needed) and the ancestors that hold them, folds aside —
   * every such row is open. A blank query is {@link #rows(List, Set)}.
   *
   * <p>Laws ({@code OutlinePageLawsTest}): every match is a row; a row that does not match holds a
   * match under it; nothing else is a row.
   */
  public static List<Row> rows(List<Lsp.Symbol> symbols, Set<String> collapsed, String query) {
    if (query.isBlank()) {
      return rows(symbols, collapsed);
    }
    var keys = keys(symbols);
    var needle = query.strip().toLowerCase(Locale.ROOT);
    var kept = new boolean[symbols.size()];
    var parent = new boolean[symbols.size()];
    var stack = new ArrayList<Integer>();
    for (int i = 0; i < symbols.size(); i++) {
      while (!stack.isEmpty() && symbols.get(stack.getLast()).depth() >= symbols.get(i).depth()) {
        stack.removeLast();
      }
      if (symbols.get(i).name().toLowerCase(Locale.ROOT).contains(needle)) {
        kept[i] = true;
        for (var a : stack) {
          kept[a] = true;
          parent[a] = true;
        }
      }
      stack.add(i);
    }
    var out = new ArrayList<Row>();
    for (int i = 0; i < symbols.size(); i++) {
      if (kept[i]) {
        out.add(new Row(symbols.get(i), keys.get(i), parent[i], true));
      }
    }
    return List.copyOf(out);
  }

  /** Each symbol's {@link #key}, made unique where a server reports the same symbol twice. */
  private static List<String> keys(List<Lsp.Symbol> symbols) {
    var keys = new ArrayList<String>(symbols.size());
    var seen = new HashMap<String, Integer>();
    for (int i = 0; i < symbols.size(); i++) {
      var base = key(symbols, i);
      int n = seen.merge(base, 1, Integer::sum);
      keys.add(n == 1 ? base : base + "#" + n);
    }
    return keys;
  }

  /**
   * The rows of {@code symbols} with those under a folded symbol left out.
   *
   * <p>Laws ({@code OutlinePageLawsTest}): with nothing folded every symbol is a row, in order; a
   * row is never under a folded one; every symbol not under a folded one is a row; no two rows
   * share a key, even when a server reports the same symbol twice.
   */
  public static List<Row> rows(List<Lsp.Symbol> symbols, Set<String> collapsed) {
    var keys = keys(symbols);
    var out = new ArrayList<Row>();
    int hiddenBelow = Integer.MAX_VALUE;
    for (int i = 0; i < symbols.size(); i++) {
      var s = symbols.get(i);
      if (s.depth() > hiddenBelow) {
        continue;
      }
      hiddenBelow = Integer.MAX_VALUE;
      var key = keys.get(i);
      boolean parent = i + 1 < symbols.size() && symbols.get(i + 1).depth() > s.depth();
      boolean open = !parent || !collapsed.contains(key);
      out.add(new Row(s, key, parent, open));
      if (!open) {
        hiddenBelow = s.depth();
      }
    }
    return List.copyOf(out);
  }

  /** The keys of every symbol of {@code symbols} that holds others: Collapse All folds them. */
  public static Set<String> parents(List<Lsp.Symbol> symbols) {
    var out = new HashSet<String>();
    for (var row : rows(symbols, Set.of())) {
      if (row.parent()) {
        out.add(row.key());
      }
    }
    return Set.copyOf(out);
  }
}
