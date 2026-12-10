package lotus.studio.domain.editor.text;

import lotus.studio.domain.lsp.Lsp;

/**
 * The whole lines a selection touches in a text: the first and last line (from 0) and where they
 * start and end in the text. Value type; every method is pure.
 *
 * <p>A selection that ends at the very start of a line (it took the line break before it) does not
 * touch that line, as in every editor; a bare caret touches its own line.
 *
 * @param first the first line touched, from 0
 * @param last the last line touched, from 0
 * @param from the index where {@code first} starts
 * @param to the index where {@code last} ends, before its line break
 */
public record SelectedLines(int first, int last, int from, int to) {

  /**
   * The lines the selection from {@code start} to {@code end} (any order, clamped to the text)
   * touches in {@code text}.
   */
  public static SelectedLines of(CharSequence text, int start, int end) {
    int a = Math.clamp(Math.min(start, end), 0, text.length());
    int b = Math.clamp(Math.max(start, end), 0, text.length());
    if (b > a && text.charAt(b - 1) == '\n') {
      b--;
    }
    int first = lineOf(text, a);
    return new SelectedLines(
        first, first + count(text, a, b), lineStart(text, a), lineEnd(text, b));
  }

  /** The text of the lines, without the line break after the last. */
  public String in(CharSequence text) {
    return Chars.substring(text, from, to);
  }

  /**
   * The lines as a span in the servers' terms: from the start of the first to the end of the last.
   */
  public Lsp.Span span(CharSequence text) {
    return new Lsp.Span(Lsp.pos(text, from), Lsp.pos(text, to));
  }

  private static int lineOf(CharSequence text, int index) {
    int n = 0;
    for (int i = Chars.indexOf(text, '\n');
        i >= 0 && i < index;
        i = Chars.indexOf(text, '\n', i + 1)) {
      n++;
    }
    return n;
  }

  /** The line breaks in {@code text} from {@code a} up to but not including index {@code b}. */
  private static int count(CharSequence text, int a, int b) {
    int n = 0;
    for (int i = Chars.indexOf(text, '\n', a);
        i >= 0 && i < b;
        i = Chars.indexOf(text, '\n', i + 1)) {
      n++;
    }
    return n;
  }

  private static int lineStart(CharSequence text, int index) {
    return index == 0 ? 0 : Chars.lastIndexOf(text, '\n', index - 1) + 1;
  }

  private static int lineEnd(CharSequence text, int index) {
    int end = Chars.indexOf(text, '\n', index);
    return end < 0 ? text.length() : end;
  }
}
