package lotus.studio.ui.editor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lotus.api.Highlighter;
import lotus.api.Style;
import lotus.kit.SyntaxTheme;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.syntax.Trees;
import lotus.syntax.Grammar;
import lotus.syntax.SyntaxTree;
import lotus.syntax.TreeColours;

/**
 * A file's colours from its Tree-sitter tree (ADR 0122), over its lexer for what the tree has not
 * read: the same instance for the same tree, theme and lexer, so the editor keeps a window's
 * colours from frame to frame. A scope is styled as the lexers' palette asks for it ({@code
 * keyword.control.java} inside {@code source.java}). Pure view; the memos hold values only.
 */
final class TreeHighlights {

  private TreeHighlights() {}

  /** What a {@link TreeColours} is made of; a tree compares by identity. */
  private record Key(SyntaxTree tree, SyntaxTheme syntax, Highlighter lexer) {}

  /** The colours made last, one per shown tree and theme; a few, so split panes keep theirs. */
  private static final Map<Key, TreeColours> COLOURS =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, TreeColours> eldest) {
          return size() > 8;
        }
      };

  private static final Map<List<Object>, Function<String, Style>> STYLES =
      new ConcurrentHashMap<>();

  /** {@code d}'s colours from its tree, over {@code lexer}, in {@code syntax}, when it has one. */
  static Optional<Highlighter> of(Studio s, Tab.Doc d, Highlighter lexer, SyntaxTheme syntax) {
    if (Trees.grammar(s.inUse().options(), d.language()).isEmpty()) {
      return Optional.empty();
    }
    var tree = s.lsp().structure().trees().of(d.file()).tree();
    if (tree.isEmpty()) {
      return Optional.empty();
    }
    var key = new Key(tree.get(), syntax, lexer);
    synchronized (COLOURS) {
      return Optional.of(
          COLOURS.computeIfAbsent(
              key, k -> new TreeColours(k.tree(), styles(syntax, k.tree().grammar()), lexer)));
    }
  }

  /** A scope's style in {@code syntax}; memoised per theme and grammar. */
  static Function<String, Style> styles(SyntaxTheme syntax, Grammar g) {
    return STYLES.computeIfAbsent(
        List.of(syntax, g),
        k -> {
          var root = g.scope();
          var suffix = "." + root.substring(root.lastIndexOf('.') + 1);
          var made = new ConcurrentHashMap<String, Style>();
          return scope -> made.computeIfAbsent(scope, x -> syntax.style(root, x + suffix));
        });
  }
}
