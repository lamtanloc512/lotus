package lotus.syntax;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lotus.api.Highlighter;
import lotus.api.Rope;
import lotus.api.Style;

/**
 * A {@link SyntaxTree}'s colours for an editor: each span's scope styled by a syntax theme, with a
 * lexer where a line highlighter is asked for. Value type: one per tree, so an editor keeps a
 * window's colours while it is handed the same instance; a span whose style sets nothing is left
 * out.
 *
 * @param tree the version of the text read
 * @param style a scope's style, the same for the same scope (memoise it once per theme)
 * @param fallback the language's lexer
 */
public record TreeColours(SyntaxTree tree, Function<String, Style> style, Highlighter fallback)
    implements Highlighter.Parsed {

  public TreeColours {
    Objects.requireNonNull(tree, "tree");
    Objects.requireNonNull(style, "style");
    Objects.requireNonNull(fallback, "fallback");
  }

  @Override
  public Rope text() {
    return tree.text();
  }

  @Override
  public List<Line> lines(int first, int last) {
    var spans = tree.spans(first, last);
    var out = new ArrayList<Line>(spans.size());
    for (var line : spans) {
      var tokens = new ArrayList<Token>(line.size());
      for (var s : line) {
        var st = style.apply(s.scope());
        if (!st.equals(Style.empty())) {
          tokens.add(new Token(s.start(), s.end(), st));
        }
      }
      out.add(new Line(tokens, START));
    }
    return out;
  }
}
