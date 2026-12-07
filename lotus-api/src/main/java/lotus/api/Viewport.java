package lotus.api;

import java.util.List;

/**
 * What of an editor's text is on screen, in terms that survive a restart: the line at the top and
 * the lines whose folds are closed. An editor tells it to the program with {@code onView} and takes
 * it back through {@link Selection#view}, so a file opens again as it was left. Value type.
 *
 * @param top the line at the top of the editor, from 0 (the header's line for a line inside a
 *     closed fold)
 * @param folds the header lines of the closed folds, ascending
 */
public record Viewport(int top, List<Integer> folds) {

  /** Nothing scrolled, nothing folded. */
  public static final Viewport START = new Viewport(0, List.of());

  /**
   * @throws IllegalArgumentException if {@code top} or a fold is negative
   */
  public Viewport {
    if (top < 0) {
      throw new IllegalArgumentException("a negative top line: " + top);
    }
    folds =
        folds.stream()
            .peek(f -> {
              if (f < 0) {
                throw new IllegalArgumentException("a negative fold line: " + f);
              }
            })
            .distinct()
            .sorted()
            .toList();
  }
}
