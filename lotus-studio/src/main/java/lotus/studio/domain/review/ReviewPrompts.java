package lotus.studio.domain.review;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import lotus.agent.Diff;
import lotus.agent.FileChange;

/**
 * What the model is asked about a session's changes, and its answers made ready to use: a review of
 * the changes as a careful engineer would write it before they are committed, and a commit message.
 * Each prompt holds the changes as a unified diff with three lines of context, files in path order,
 * cut at {@link #DIFF} characters.
 *
 * <p>Pure functions (FP). Laws ({@code ReviewPromptsLawsTest}): a prompt holds the request's title
 * and every file's path while the diff fits, never more than {@link #DIFF} characters of diff; an
 * answer is stripped of a fence and quotes around it, and cleaning twice is cleaning once.
 */
public final class ReviewPrompts {

  /** How much of the diff the model sees, in characters. */
  public static final int DIFF = 12_000;

  private ReviewPrompts() {}

  /** {@code changes} as a unified diff, files in path order, cut at {@code limit} characters. */
  public static String diff(Collection<FileChange> changes, int limit) {
    var diff = new StringBuilder();
    for (var c : changes.stream().sorted(Comparator.comparing(FileChange::path)).toList()) {
      diff.append("--- a/").append(c.path()).append("\n+++ b/").append(c.path()).append('\n');
      for (var h : Diff.hunks(Diff.lines(c.before(), c.after()), 3)) {
        diff.append("@@ -").append(h.oldStart()).append(" +").append(h.newStart()).append(" @@\n");
        for (var l : h.lines()) {
          diff.append(
                  switch (l.kind()) {
                    case ADDED -> '+';
                    case REMOVED -> '-';
                    case SAME -> ' ';
                  })
              .append(l.text())
              .append('\n');
        }
      }
      if (diff.length() > limit) {
        break;
      }
    }
    return diff.length() > limit ? diff.substring(0, limit) + "\n… (cut)" : diff.toString();
  }

  /**
   * What the model is asked for its review of {@code changes}, made for the request {@code title}.
   */
  public static String review(String title, Collection<FileChange> changes) {
    return """
    Review these changes, made for the request "%s", as a careful senior engineer would before they \
    are committed. Answer in Markdown: one or two sentences on what the change does; then the \
    problems you see, most serious first, each a list item that names the file and line as \
    `path:line`, says why it matters and what to do; then smaller suggestions, if any. Say plainly \
    when you see no problem. Do not restate the diff.

    %s\
    """
        .formatted(title, diff(changes, DIFF));
  }

  /** What the model is asked for a commit message for {@code changes}. */
  public static String message(String title, Collection<FileChange> changes) {
    return """
    Write a git commit message for these changes, made for the request "%s". Answer with the message \
    only: a summary line under 72 characters in the imperative, then, if it helps, a blank line and a \
    few lines on why. No code fences, no quotes.

    %s\
    """
        .formatted(title, diff(changes, DIFF));
  }

  /** The model's answer without a code fence or quotes around it, stripped. */
  public static String cleaned(String answer) {
    var t = answer.replace("\r", "").strip();
    if (t.startsWith("```")) {
      int nl = t.indexOf('\n');
      t = nl < 0 ? "" : t.substring(nl + 1);
      int end = t.lastIndexOf("```");
      t = end < 0 ? t : t.substring(0, end);
      t = t.strip();
    }
    if (t.length() > 1
        && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("'") && t.endsWith("'"))) {
      t = t.substring(1, t.length() - 1).strip();
    }
    return t;
  }

  /**
   * What the agent is told to do with the review the model wrote: fix what it found, the review
   * quoted after.
   */
  public static String fix(String review) {
    return "Fix the problems this review of your changes found, then say what you changed:\n\n"
        + review.strip();
  }

  /**
   * The review's {@code comments} as a request to the agent: each with its file and place, then
   * what it says, for the agent to address them in the code (ADR 0136).
   */
  public static String comments(List<Review.Comment> comments) {
    var out = new StringBuilder("Please address these review comments on the changes:\n");
    for (var c : comments) {
      out.append("\n- ").append(c.path());
      if (!c.place().isEmpty()) {
        out.append(", ").append(c.place());
      }
      out.append("\n  ").append(c.text().strip().replace("\n", "\n  "));
    }
    return out.append('\n').toString();
  }
}
