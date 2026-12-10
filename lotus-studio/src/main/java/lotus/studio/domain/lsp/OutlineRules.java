package lotus.studio.domain.lsp;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.studio.domain.editor.Tab;

/**
 * The caret's place in a file's outline ({@link Outline}): the symbol it is in and the symbols that
 * hold that one, as the editor's breadcrumbs show them. Pure.
 *
 * <p>Laws ({@code OutlineRulesLawsTest}): when a symbol holds the caret, {@link #current} is one
 * that does and none deeper does; the last of {@link #path} is {@link #current}; the depths of
 * {@link #path} go up by one from the first; each comes before the next in the outline; {@link
 * #follow} is about the served file's text, keeps what it knows of that file, and follows itself.
 */
public final class OutlineRules {

  private OutlineRules() {}

  /** How long the text must rest before its outline is asked for. */
  public static final Duration REST = Duration.ofMillis(400);

  /** How long to wait before asking again a server that is still loading and answered nothing. */
  public static final Duration RETRY = Duration.ofSeconds(2);

  /**
   * The symbol the caret at {@code caret} is in: the deepest whose whole ({@link Lsp.Symbol#range})
   * holds it, else, when none does (a server that gives names alone), the last whose name starts at
   * or before it.
   */
  public static Optional<Lsp.Symbol> current(List<Lsp.Symbol> symbols, Lsp.Pos caret) {
    Lsp.Symbol inside = null;
    Lsp.Symbol before = null;
    for (var s : symbols) {
      if (holds(s.range(), caret) && (inside == null || s.depth() >= inside.depth())) {
        inside = s;
      }
      if (s.at().span().start().compareTo(caret) <= 0) {
        before = s;
      }
    }
    return Optional.ofNullable(inside != null ? inside : before);
  }

  /**
   * The symbols from the outermost down to the one the caret at {@code caret} is in ({@link
   * #current}): each the nearest symbol before the next one that is one level shallower. Empty when
   * the caret is in none.
   */
  public static List<Lsp.Symbol> path(List<Lsp.Symbol> symbols, Lsp.Pos caret) {
    var here = current(symbols, caret);
    if (here.isEmpty()) {
      return List.of();
    }
    var out = new ArrayList<Lsp.Symbol>();
    var next = here.get();
    out.add(next);
    for (int i = symbols.indexOf(next) - 1; i >= 0 && next.depth() > 0; i--) {
      var s = symbols.get(i);
      if (s.depth() == next.depth() - 1) {
        out.add(s);
        next = s;
      }
    }
    return List.copyOf(out.reversed());
  }

  /**
   * What {@code o} becomes when the editor shows {@code served}, a file a server serves (empty for
   * none): nothing asked without one; as it was when it is already about that file's text; else
   * asking for that text, keeping the symbols known for the file.
   */
  public static Outline follow(Outline o, Optional<Tab.Doc> served) {
    if (served.isEmpty()) {
      return o instanceof Outline.Idle ? o : Outline.NONE;
    }
    var d = served.get();
    return o.about(d.file(), d.text())
        ? o
        : new Outline.Asking(d.file(), d.text(), o.symbols(d.file()));
  }

  /** Whether {@code span} holds {@code at}, both ends counted. */
  public static boolean holds(Lsp.Span span, Lsp.Pos at) {
    return span.start().compareTo(at) <= 0 && at.compareTo(span.end()) <= 0;
  }
}
