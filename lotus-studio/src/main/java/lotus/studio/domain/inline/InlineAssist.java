package lotus.studio.domain.inline;

import java.nio.file.Path;
import java.util.Objects;

/**
 * Inline Assist under way: the lines of a file the model is asked to rewrite as the user says, the
 * words the user wrote, and the model's answer once it came. Value type.
 *
 * <p>Laws ({@code InlineAssistLawsTest}): the lines a selection touches start at a line's start and
 * end after a line break or at the text's end, and hold the whole selection; a selection that ends
 * at a line's start leaves that line out. An answer is cleaned of a code fence and of blank lines
 * around it, keeps its indentation, and ends in a line break exactly when the lines it replaces
 * did. The prompt holds the user's words and the lines.
 *
 * @param file the file
 * @param start where the lines start in its text
 * @param end where they end
 * @param original the lines when the assist began
 * @param instruction what the user asks
 * @param phase where the assist is
 * @param proposal the model's lines, once it answered; empty before
 */
public record InlineAssist(
    Path file,
    int start,
    int end,
    String original,
    String instruction,
    Phase phase,
    String proposal) {

  /** Where the assist is. */
  public enum Phase {
    /** The user writes what to do. */
    TYPING,
    /** The model is asked. */
    ASKING,
    /** The model's lines are shown, to accept or discard. */
    PROPOSED
  }

  public InlineAssist {
    Objects.requireNonNull(file, "file");
    Objects.requireNonNull(original, "original");
    Objects.requireNonNull(instruction, "instruction");
    Objects.requireNonNull(phase, "phase");
    Objects.requireNonNull(proposal, "proposal");
  }

  /**
   * The assist on the lines of {@code file}'s {@code text} a selection from {@code from} to {@code
   * to} touches, nothing asked yet.
   */
  public static InlineAssist begin(Path file, CharSequence text, int from, int to) {
    var range = lines(text, from, to);
    return new InlineAssist(
        file,
        range[0],
        range[1],
        text.subSequence(range[0], range[1]).toString(),
        "",
        Phase.TYPING,
        "");
  }

  /** With the user's words {@code text}. */
  public InlineAssist instruction(String text) {
    return new InlineAssist(file, start, end, original, text, phase, proposal);
  }

  /** At {@code p}, with the model's lines {@code text}. */
  public InlineAssist phase(Phase p, String text) {
    return new InlineAssist(file, start, end, original, instruction, p, text);
  }

  /** Whether {@code text} still holds the lines where the assist began. */
  public boolean fits(CharSequence text) {
    return text.length() >= end && text.subSequence(start, end).toString().equals(original);
  }

  /**
   * The lines a selection from {@code from} to {@code to} touches in {@code text}: from the start
   * of the first to the end of the last, its line break included; the caret's line when nothing is
   * selected. A selection that ends at a line's start does not take that line.
   */
  public static int[] lines(CharSequence text, int from, int to) {
    int a = Math.clamp(Math.min(from, to), 0, text.length());
    int b = Math.clamp(Math.max(from, to), 0, text.length());
    if (b > a && text.charAt(b - 1) == '\n') {
      b--;
    }
    int first = a;
    while (first > 0 && text.charAt(first - 1) != '\n') {
      first--;
    }
    int last = b;
    while (last < text.length() && text.charAt(last) != '\n') {
      last++;
    }
    return new int[] {first, last < text.length() ? last + 1 : last};
  }

  /** What the model is asked: the file around the lines, the lines, and the user's words. */
  public static String prompt(String path, CharSequence text, int start, int end, String asks) {
    var before = text.subSequence(Math.max(0, start - 3000), start);
    var after = text.subSequence(end, Math.min(text.length(), end + 1500));
    return """
    Rewrite the selected lines of %s as the user asks. Answer with the new lines only, exactly as they \
    should stand in the file (same indentation style), with no explanation and no code fences.

    The user asks: %s

    The file before the selection:
    <before>
    %s</before>

    The selected lines:
    <selection>
    %s</selection>

    The file after the selection:
    <after>
    %s</after>
    """
        .formatted(path, asks.strip(), before, text.subSequence(start, end), after);
  }

  /**
   * The model's answer as the lines to put in: without a code fence around it or blank lines before
   * and after, its indentation kept, ending in a line break when {@code original} did.
   */
  public static String clean(String answer, String original) {
    var t = answer;
    var fenced = t.strip();
    if (fenced.startsWith("```")) {
      int nl = fenced.indexOf('\n');
      t = nl < 0 ? "" : fenced.substring(nl + 1);
      int close = t.lastIndexOf("```");
      if (close >= 0) {
        t = t.substring(0, close);
      }
    }
    t = t.replaceFirst("^([ \\t]*\\r?\\n)+", "").stripTrailing();
    return original.endsWith("\n") ? t + "\n" : t;
  }
}
