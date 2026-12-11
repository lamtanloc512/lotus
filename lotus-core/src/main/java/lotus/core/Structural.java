package lotus.core;

import lotus.api.Rope;
import lotus.api.TextRange;

/**
 * Expand Selection by the text's own shape, pure: what an editor grows a selection to when no
 * language server gives it ranges. From a selection, the next range is the smallest of these that
 * holds it and is larger: the word it is in; the inside of the string it is in, then the string
 * with its quotes; the inside of the brackets around it, then the brackets with their delimiters;
 * its lines from their first character that is not blank; the indented block it is in, then that
 * block with the line that heads it; the whole text.
 *
 * <p>It reads characters, not syntax: a bracket in a string or a comment counts like any other (as
 * in {@link Brackets}), and quotes pair on one line only. Brackets are looked for at most {@link
 * #REACH} characters each way and blocks at most {@link #LINES} lines each way; beyond them the
 * next range is the whole text.
 *
 * <p>Laws ({@code StructuralLawsTest}): {@link #grow} holds the range it is given and lies within
 * the text; it is larger unless the range is the whole text, which it gives back; neither of its
 * ends splits a surrogate pair.
 */
final class Structural {

  private Structural() {}

  /** How many characters on each side of a selection are read for the brackets around it. */
  static final int REACH = 1 << 20;

  /** How many lines on each side of a selection are read for the block around it. */
  static final int LINES = 20_000;

  private static final String OPENERS = "([{";
  private static final String CLOSERS = ")]}";
  private static final String QUOTES = "\"'`";

  /** The next range around {@code range} in {@code text}. */
  static TextRange grow(Rope text, TextRange range) {
    int length = text.length();
    int s = Math.min(range.start(), length);
    int e = Math.min(range.end(), length);
    var best = new Best(s, e, length);
    word(text, s, e, best);
    quotes(text, s, e, best);
    brackets(text, s, e, best);
    blocks(text, s, e, best);
    return snapped(text, best.start, best.end);
  }

  /** The smallest range seen that holds {@code [s, e)} and is larger. */
  private static final class Best {
    final int s;
    final int e;
    int start;
    int end;

    Best(int s, int e, int length) {
      this.s = s;
      this.e = e;
      this.start = 0;
      this.end = length;
    }

    /**
     * Whether {@code [a, b)} is taken: it holds the range, is larger, and is smaller than the best.
     */
    boolean offer(int a, int b) {
      if (a > s || b < e || (a == s && b == e)) {
        return false;
      }
      if (b - a < end - start) {
        start = a;
        end = b;
        return true;
      }
      return false;
    }
  }

  private static boolean wordChar(int cp) {
    return Character.isLetterOrDigit(cp) || cp == '_' || cp == '$';
  }

  private static void word(Rope text, int s, int e, Best best) {
    for (int i = s; i < e; ) {
      int cp = Character.codePointAt(text, i);
      if (!wordChar(cp)) {
        return;
      }
      i += Character.charCount(cp);
    }
    int a = s;
    while (a > 0) {
      int cp = Character.codePointBefore(text, a);
      if (!wordChar(cp)) {
        break;
      }
      a -= Character.charCount(cp);
    }
    int b = e;
    while (b < text.length()) {
      int cp = Character.codePointAt(text, b);
      if (!wordChar(cp)) {
        break;
      }
      b += Character.charCount(cp);
    }
    best.offer(a, b);
  }

  private static void quotes(Rope text, int s, int e, Best best) {
    int line = text.lineOf(s);
    int from = text.lineStart(line);
    int to = text.lineEnd(line);
    if (e > to || to - from > REACH) {
      return;
    }
    var chars = text.slice(from, to).toString();
    char open = 0;
    int at = -1;
    for (int i = 0; i < chars.length(); i++) {
      char c = chars.charAt(i);
      if (open != 0 && c == '\\') {
        i++;
        continue;
      }
      if (open == 0 && QUOTES.indexOf(c) >= 0) {
        open = c;
        at = i;
      } else if (open != 0 && c == open) {
        int q1 = from + at;
        int q2 = from + i;
        if (q1 + 1 <= s && q2 >= e) {
          best.offer(q1 + 1, q2);
        }
        if (q1 <= s && q2 + 1 >= e) {
          best.offer(q1, q2 + 1);
        }
        open = 0;
      }
    }
  }

  private static void brackets(Rope text, int s, int e, Best best) {
    int from = Math.max(0, s - REACH);
    int to = Math.min(text.length(), e + REACH);
    var w = text.slice(from, to).toString();
    int[] depth = new int[OPENERS.length()];
    for (int i = s - from - 1; i >= 0; i--) {
      char c = w.charAt(i);
      int close = CLOSERS.indexOf(c);
      if (close >= 0) {
        depth[close]++;
        continue;
      }
      int kind = OPENERS.indexOf(c);
      if (kind < 0) {
        continue;
      }
      if (depth[kind] > 0) {
        depth[kind]--;
        continue;
      }
      int partner = partner(w, i, kind);
      if (partner < 0 || from + partner + 1 < e) {
        continue;
      }
      int open = from + i;
      int shut = from + partner;
      best.offer(open + 1, shut);
      best.offer(open, shut + 1);
      return;
    }
  }

  /**
   * The closer of the opener at {@code i} of {@code kind}, counting only its own kind; -1 if none.
   */
  private static int partner(String w, int i, int kind) {
    char open = OPENERS.charAt(kind);
    char close = CLOSERS.charAt(kind);
    int depth = 0;
    for (int j = i; j < w.length(); j++) {
      char c = w.charAt(j);
      if (c == open) {
        depth++;
      } else if (c == close && --depth == 0) {
        return j;
      }
    }
    return -1;
  }

  private static void blocks(Rope text, int s, int e, Best best) {
    var lines = Lines.of(text);
    int l0 = lines.lineOf(s);
    int l1 = e > s && e == lines.start(lines.lineOf(e)) ? lines.lineOf(e - 1) : lines.lineOf(e);
    l1 = Math.max(l0, l1);
    best.offer(Math.min(s, firstShown(lines, l0)), Math.max(e, lines.end(l1)));
    int least = Integer.MAX_VALUE;
    for (int l = l0; l <= l1 && l - l0 < LINES; l++) {
      int d = Folds.indent(lines.line(l));
      if (d >= 0) {
        least = Math.min(least, d);
      }
    }
    if (least == Integer.MAX_VALUE) {
      return;
    }
    int top = l0;
    int bottom = l1;
    int floor = Math.max(0, l0 - LINES);
    int ceiling = Math.min(lines.count() - 1, l1 + LINES);
    while (true) {
      while (top > floor && within(lines, top - 1, least)) {
        top--;
      }
      while (bottom < ceiling && within(lines, bottom + 1, least)) {
        bottom++;
      }
      int a = top;
      while (a < bottom && Folds.indent(lines.line(a)) < 0) {
        a++;
      }
      int b = bottom;
      while (b > a && Folds.indent(lines.line(b)) < 0) {
        b--;
      }
      if (best.offer(Math.min(s, firstShown(lines, a)), Math.max(e, lines.end(b)))) {
        return;
      }
      if (top == floor) {
        return;
      }
      int header = top - 1;
      int d = Folds.indent(lines.line(header));
      if (best.offer(Math.min(s, firstShown(lines, header)), Math.max(e, lines.end(b)))) {
        return;
      }
      top = header;
      least = d;
    }
  }

  private static boolean within(Lines lines, int line, int least) {
    int d = Folds.indent(lines.line(line));
    return d < 0 || d >= least;
  }

  private static int firstShown(Lines lines, int line) {
    var text = lines.line(line);
    int i = 0;
    while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
      i++;
    }
    return lines.start(line) + i;
  }

  private static TextRange snapped(Rope text, int start, int end) {
    if (start > 0
        && start < text.length()
        && Character.isLowSurrogate(text.charAt(start))
        && Character.isHighSurrogate(text.charAt(start - 1))) {
      start--;
    }
    if (end > 0
        && end < text.length()
        && Character.isLowSurrogate(text.charAt(end))
        && Character.isHighSurrogate(text.charAt(end - 1))) {
      end++;
    }
    return new TextRange(start, end);
  }
}
