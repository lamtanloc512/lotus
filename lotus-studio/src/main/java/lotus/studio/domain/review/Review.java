package lotus.studio.domain.review;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.git.Patch;

/**
 * One session's changes under review: the files the agent changed, the one whose diff is shown, the
 * hunk or line picked in it, which files the commit takes, the message it writes, and what went
 * wrong. Value type; every change is a new value.
 *
 * <p>Laws ({@code ReviewLawsTest}): {@link #files} names each file once and {@link #shown} is one
 * of them, empty exactly when none are; {@link #selected} names files of {@link #files}; {@link
 * #patch} is a diff of the shown file and is there exactly when one was read, which {@link #show}
 * drops; {@link #spot} lies inside that patch; {@link #show} and {@link #toggle} of a file that is
 * not listed change nothing, and {@link #show} of a listed one reads its diff again; {@link #typed}
 * changes only the message; {@link #committable} is exactly something selected, a message that says
 * something, and nothing loading.
 *
 * @param session the session whose work this reviews, as the agent names it
 * @param files the files it changed, as the session lists them, relative to the open folder with
 *     {@code /}
 * @param shown the file whose diff is drawn, or empty while none is listed
 * @param patch that file's diff, once read
 * @param loading whether an answer is still coming: a diff being read, or the commit that runs
 * @param selected the files the commit takes
 * @param message the commit message being written
 * @param spot the hunk or line picked in the shown diff: one comment attaches there
 * @param error why the last thing asked failed, or empty
 */
public record Review(
    String session,
    List<String> files,
    Optional<String> shown,
    Optional<Patch> patch,
    boolean loading,
    Set<String> selected,
    String message,
    Optional<Spot> spot,
    Optional<String> error) {

  /**
   * A hunk of the shown diff, or one of its lines: where the user is, and where a comment would
   * attach. Value type.
   *
   * @param hunk the hunk's index in the patch
   * @param line the line's index in the hunk, or -1 for the hunk's own title
   */
  public record Spot(int hunk, int line) {
    public Spot {
      if (hunk < 0) {
        throw new IllegalArgumentException("not a hunk: " + hunk);
      }
      if (line < -1) {
        throw new IllegalArgumentException("not a line of a hunk: " + line);
      }
    }

    /** The title row of hunk {@code index}, which stands for the whole hunk. */
    public static Spot hunk(int index) {
      return new Spot(index, -1);
    }
  }

  public Review {
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(shown, "shown");
    Objects.requireNonNull(patch, "patch");
    Objects.requireNonNull(message, "message");
    Objects.requireNonNull(spot, "spot");
    Objects.requireNonNull(error, "error");
    files = List.copyOf(new LinkedHashSet<>(files));
    selected = Set.copyOf(new LinkedHashSet<>(selected));
    if (files.isEmpty()) {
      shown = Optional.empty();
      patch = Optional.empty();
      loading = false;
    } else if (shown.isEmpty() || !files.contains(shown.get())) {
      shown = Optional.of(files.getFirst());
      patch = Optional.empty();
    }
    if (patch.isEmpty() || spot.isEmpty() || !inside(spot.get(), patch.get())) {
      spot = Optional.empty();
    }
    if (!files.containsAll(selected)) {
      var kept = new LinkedHashSet<String>();
      for (var file : files) {
        if (selected.contains(file)) {
          kept.add(file);
        }
      }
      selected = Set.copyOf(kept);
    }
  }

  /**
   * A review of {@code files} of the session {@code session}: all of them in the commit, the first
   * shown, nothing read yet.
   */
  public static Review of(String session, List<String> files) {
    return new Review(
        session,
        files,
        Optional.empty(),
        Optional.empty(),
        false,
        Set.copyOf(new LinkedHashSet<>(files)),
        "",
        Optional.empty(),
        Optional.empty());
  }

  /**
   * {@code file} shown, with its diff dropped until {@link #read} gives it; nothing if unlisted.
   */
  public Review show(String file) {
    if (!files.contains(file)) {
      return this;
    }
    return new Review(
        session, files, Optional.of(file), Optional.empty(), true, selected, message, spot, error);
  }

  /** The diff {@code patch} of the shown file, read: nothing is loading, and nothing failed. */
  public Review read(Patch patch) {
    return new Review(
        session,
        files,
        shown,
        Optional.of(patch),
        false,
        selected,
        message,
        Optional.empty(),
        Optional.empty());
  }

  /** The files {@code listed} left: the ones still changed on disk, in their own order. */
  public Review listed(List<String> listed) {
    return new Review(session, listed, shown, patch, loading, selected, message, spot, error);
  }

  /** Waiting for an answer to what was asked, so nothing more is asked until it comes. */
  public Review sent() {
    return loading
        ? this
        : new Review(session, files, shown, patch, true, selected, message, spot, error);
  }

  /** What failed, {@code why}, as the panel says it; nothing is loading any more. */
  public Review failed(String why) {
    return new Review(
        session, files, shown, patch, false, selected, message, spot, Optional.of(why));
  }

  /** {@code text} as the commit message. */
  public Review typed(String text) {
    return text.equals(message)
        ? this
        : new Review(session, files, shown, patch, loading, selected, text, spot, error);
  }

  /** {@code file} in the commit, or out of it; nothing if it is not listed. */
  public Review toggle(String file) {
    if (!files.contains(file)) {
      return this;
    }
    var next = new LinkedHashSet<>(selected);
    if (!next.remove(file)) {
      next.add(file);
    }
    return new Review(session, files, shown, patch, loading, next, message, spot, error);
  }

  /** Every file in the commit, or none when they all are already. */
  public Review toggleAll() {
    return new Review(
        session,
        files,
        shown,
        patch,
        loading,
        allSelected() ? Set.of() : Set.copyOf(files),
        message,
        spot,
        error);
  }

  /** {@code at} picked in the shown diff; nothing when it does not lie inside it. */
  public Review spot(Spot at) {
    if (patch.isEmpty() || !inside(at, patch.get())) {
      return this;
    }
    return new Review(
        session, files, shown, patch, loading, selected, message, Optional.of(at), error);
  }

  /** The files the commit takes, in the order they are listed. */
  public List<String> committing() {
    var out = new ArrayList<String>(selected.size());
    for (var file : files) {
      if (selected.contains(file)) {
        out.add(file);
      }
    }
    return List.copyOf(out);
  }

  /** Whether every listed file is in the commit. */
  public boolean allSelected() {
    return !files.isEmpty() && selected.containsAll(files);
  }

  /**
   * Whether a commit can be asked: something is selected, the message says something, and no answer
   * is still coming.
   */
  public boolean committable() {
    return !loading && !selected.isEmpty() && !message.isBlank();
  }

  /** Whether {@code at} names a hunk of {@code patch} and a line that hunk holds. */
  private static boolean inside(Spot at, Patch patch) {
    if (at.hunk() >= patch.hunks().size()) {
      return false;
    }
    return at.line() < patch.hunks().get(at.hunk()).lines().size();
  }
}
