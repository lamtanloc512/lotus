package lotus.pad.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.agent.Json;
import lotus.git.Patch;
import lotus.pad.text.Memo;

/**
 * Line diffs and tool inputs as the views draw them, worked out once while they keep being drawn:
 * the transcript, the right panel and the review dialog draw the same changes every frame, and a
 * diff or a parse of a large input each time cost seconds a frame on a session that wrote a file of
 * 20,000 lines. Pure from outside: each answer is the function's ({@link Diff#lines}, {@link
 * Json#object}).
 */
public final class Diffs {

  private Diffs() {}

  private record Pair(String before, String after) {}

  /** Diffs drawn lately, bounded in entries and in the characters of the texts they compare. */
  private static final Memo<Pair, List<Diff.Line>> LINES =
      new Memo<>(8192, 32_000_000, p -> p.before().length() + p.after().length());

  /** Tool inputs read lately, bounded in entries and characters. */
  private static final Memo<String, Optional<Json.Obj>> INPUTS =
      new Memo<>(8192, 32_000_000, String::length);

  private static final Memo<String, Optional<PatchCount>> PATCH_COUNTS =
      new Memo<>(8192, 32_000_000, String::length);

  /** The number of added and removed lines in one tool call's patch. */
  public record PatchCount(int added, int removed) {}

  /** How many diffs were worked out, and inputs read, rather than remembered. For tests. */
  public static volatile int computed, parsed;

  /**
   * {@link Diff#lines}{@code (before, after)}. A text written whole (nothing before) is every line
   * added, read off without a search.
   */
  public static List<Diff.Line> lines(String before, String after) {
    return LINES.get(
        new Pair(before, after),
        p -> {
          computed++;
          if (!p.before().isEmpty()) {
            return Diff.lines(p.before(), p.after());
          }
          var out = new ArrayList<Diff.Line>();
          int n = 0;
          for (var line : split(p.after())) {
            n++;
            out.add(new Diff.Line(Diff.Kind.ADDED, 0, n, line));
          }
          return List.copyOf(out);
        });
  }

  /**
   * The lines of {@code text} as {@link Diff#lines} reads them: a final line break ends the last
   * line.
   */
  private static List<String> split(String text) {
    if (text.isEmpty()) {
      return List.of();
    }
    var lines = new ArrayList<>(List.of(text.split("\n", -1)));
    if (text.endsWith("\n")) {
      lines.removeLast();
    }
    return lines;
  }

  /** The lines of {@code c} still to review, as {@link FileChange#lines}. */
  public static List<Diff.Line> lines(FileChange c) {
    return lines(c.accepted(), c.after());
  }

  /** {@link FileChange#hunks}. */
  public static List<Diff.Hunk> hunks(FileChange c) {
    return Diff.hunks(lines(c), FileChange.CONTEXT);
  }

  /** {@link FileChange#counts}. */
  public static int[] counts(FileChange c) {
    return counts(lines(c));
  }

  /** Lines added and removed among {@code lines}. */
  public static int[] counts(List<Diff.Line> lines) {
    int added = 0;
    int removed = 0;
    for (var l : lines) {
      switch (l.kind()) {
        case ADDED -> added++;
        case REMOVED -> removed++;
        case SAME -> {}
      }
    }
    return new int[] {added, removed};
  }

  /** Per-call line counts from Codex's patch input, when every file's patch can be read. */
  public static Optional<PatchCount> patchCount(String input) {
    return PATCH_COUNTS.get(input, raw -> Diffs.input(raw).flatMap(Diffs::countPatches));
  }

  private static Optional<PatchCount> countPatches(Json.Obj input) {
    int added = 0;
    int removed = 0;
    for (var member : input.array("patches")) {
      if (!(member instanceof Json.Obj patch) || patch.text("diff").isEmpty()) {
        return Optional.empty();
      }
      var diff = patch.text("diff").orElseThrow();
      switch (patch.text("kind").orElse("")) {
        case "add" -> added += (int) diff.lines().count();
        case "delete" -> removed += (int) diff.lines().count();
        case "update" -> {
          try {
            var parsed = Patch.parse(diff);
            if (parsed.hunks().isEmpty() || parsed.binary()) {
              return Optional.empty();
            }
            for (var hunk : parsed.hunks()) {
              for (var line : hunk.lines()) {
                switch (line.kind()) {
                  case ADDED -> added++;
                  case REMOVED -> removed++;
                  case SAME -> {}
                }
              }
            }
          } catch (IllegalArgumentException e) {
            return Optional.empty();
          }
        }
        default -> {
          return Optional.empty();
        }
      }
    }
    return added == 0 && removed == 0
        ? Optional.empty()
        : Optional.of(new PatchCount(added, removed));
  }

  /**
   * The {old_string, new_string} pairs of a multi_edit call's {@code edits} array, in order; empty
   * when the input is not JSON.
   */
  public static List<String[]> editPairs(String json) {
    var pairs = new ArrayList<String[]>();
    for (var edit : input(json).map(o -> o.array("edits")).orElse(List.of())) {
      if (edit instanceof Json.Obj e) {
        pairs.add(new String[] {e.text("old_string").orElse(""), e.text("new_string").orElse("")});
      }
    }
    return pairs;
  }

  /**
   * The number argument {@code name} of a tool's JSON input as written, or {@code ""} when it is
   * not a number there.
   */
  public static String number(String input, String name) {
    return input(input)
        .flatMap(o -> o.get(name))
        .map(n -> n instanceof Json.Num(var text) ? text : "")
        .orElse("");
  }

  /** {@link Json#object}{@code (input)}. */
  public static Optional<Json.Obj> input(String input) {
    return INPUTS.get(
        input,
        i -> {
          parsed++;
          return Json.object(i);
        });
  }
}
