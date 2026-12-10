package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lotus.api.Viewport;

/**
 * What the window keeps to be left and found again: what of each open file is on screen, the files
 * whose editors are asked to be as they were left, and whether quitting was asked once already.
 * Value type.
 *
 * @param views the line at the top and the closed folds of each open file, as its editor last said
 * @param restoring the files whose editor is asked, once, to put its selection and scroll back
 * @param quitArmed quitting was asked once with unsaved files that are not kept: asking again quits
 *     without them
 * @param tokens how many restores were asked so far, so each asks its editor once
 */
public record Workbench(
    Map<Path, Viewport> views, Map<Path, Restore> restoring, boolean quitArmed, int tokens) {

  /** Nothing known yet. */
  public static final Workbench NONE = new Workbench(Map.of(), Map.of(), false, 0);

  public Workbench {
    views = Map.copyOf(views);
    restoring = Map.copyOf(restoring);
  }

  /**
   * An editor asked to be as it was left. Value type.
   *
   * @param anchor where the selection starts
   * @param caret where the caret is
   * @param view the line at its top and its closed folds
   * @param token the editor applies it once per token
   */
  public record Restore(int anchor, int caret, Viewport view, int token) {
    public Restore {
      Objects.requireNonNull(view, "view");
    }
  }

  /** {@code file}'s editor shows {@code view}. */
  public Workbench viewed(Path file, Viewport view) {
    if (view.equals(views.get(file))) {
      return this;
    }
    var out = new HashMap<>(views);
    out.put(file, view);
    return new Workbench(out, restoring, quitArmed, tokens);
  }

  /**
   * {@code file}'s editor asked to select from {@code anchor} to {@code caret} and show {@code
   * view}.
   */
  public Workbench restore(Path file, int anchor, int caret, Viewport view) {
    var out = new HashMap<>(restoring);
    out.put(file, new Restore(anchor, caret, view, tokens + 1));
    var seen = new HashMap<>(views);
    seen.put(file, view);
    return new Workbench(seen, out, quitArmed, tokens + 1);
  }

  /** Only what is kept of the files {@code open}. */
  public Workbench keep(Set<Path> open) {
    if (open.containsAll(views.keySet()) && open.containsAll(restoring.keySet())) {
      return this;
    }
    var v = new HashMap<>(views);
    v.keySet().retainAll(open);
    var r = new HashMap<>(restoring);
    r.keySet().retainAll(open);
    return new Workbench(v, r, quitArmed, tokens);
  }

  public Workbench quitArmed(boolean on) {
    return on == quitArmed ? this : new Workbench(views, restoring, on, tokens);
  }
}
