package lotus.studio.domain.review;

import java.util.ArrayList;
import java.util.Comparator;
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
 * changes only the message; a comment names a file of the list, keeps one per place in the order of
 * file and position, is written only on the picked spot of the shown file, and blank text takes it
 * away; {@link #committable} is exactly something selected, a message that says something, and
 * nothing loading.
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
 * @param comments the comments written on lines of the changed files, by file and position
 * @param error why the last thing asked failed, or empty
 * @param assist what the model is asked to write: its review of the changes, a commit message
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
    List<Comment> comments,
    Optional<String> error,
    Assist assist) {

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

  /**
   * A note the user wrote on a hunk or a line of a changed file, which the commit carries. Value
   * type.
   *
   * @param path the file, as the review lists it
   * @param spot the hunk or line it is about
   * @param text what it says, never blank
   * @param place where that is in the file, read from the diff when it was written: {@code line
   *     205: var java = …}, {@code removed line 195: …}, {@code lines 193–219}; empty if unknown
   */
  public record Comment(String path, Spot spot, String text, String place) {
    public Comment {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(spot, "spot");
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(place, "place");
      if (path.isBlank()) {
        throw new IllegalArgumentException("a comment names a file");
      }
      if (text.isBlank()) {
        throw new IllegalArgumentException("a comment says something");
      }
    }

    /** The order they are kept and written in: by file, then by hunk, then by line. */
    public static final Comparator<Comment> ORDER =
        Comparator.comparing(Comment::path)
            .thenComparingInt(c -> c.spot().hunk())
            .thenComparingInt(c -> c.spot().line());

    /** Whether this comment is about the same place as {@code other}. */
    public boolean at(Comment other) {
      return path.equals(other.path()) && spot.equals(other.spot());
    }

    /** A comment on {@code spot} of {@code path} saying {@code text}, its place unknown. */
    public Comment(String path, Spot spot, String text) {
      this(path, spot, text, "");
    }

    /** This comment saying {@code text}. */
    public Comment saying(String text) {
      return new Comment(path, spot, text, place);
    }

    /**
     * Where {@code at} is in the file {@code patch} diffs: the new line's number and text, a
     * removed line's old number and text, or a hunk's lines in the new file.
     */
    public static String place(Patch patch, Spot at) {
      if (at.hunk() >= patch.hunks().size()) {
        return "";
      }
      var h = patch.hunks().get(at.hunk());
      if (at.line() < 0 || at.line() >= h.lines().size()) {
        int count = (int) h.lines().stream().filter(l -> l.kind() != Patch.Kind.REMOVED).count();
        return "lines " + h.newStart() + "–" + (h.newStart() + Math.max(0, count - 1));
      }
      int before = h.oldStart();
      int after = h.newStart();
      for (int i = 0; i < at.line(); i++) {
        switch (h.lines().get(i).kind()) {
          case SAME -> {
            before++;
            after++;
          }
          case ADDED -> after++;
          case REMOVED -> before++;
        }
      }
      var l = h.lines().get(at.line());
      var text = l.text().strip();
      var cut = text.length() > 120 ? text.substring(0, 120) + "…" : text;
      return l.kind() == Patch.Kind.REMOVED
          ? "removed line " + before + ": " + cut
          : "line " + after + ": " + cut;
    }
  }

  public Review {
    Objects.requireNonNull(session, "session");
    Objects.requireNonNull(shown, "shown");
    Objects.requireNonNull(patch, "patch");
    Objects.requireNonNull(message, "message");
    Objects.requireNonNull(spot, "spot");
    Objects.requireNonNull(error, "error");
    Objects.requireNonNull(assist, "assist");
    comments = List.copyOf(sorted(comments));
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
        List.of(),
        Optional.empty(),
        Assist.NONE);
  }

  /**
   * {@code file} shown, with its diff dropped until {@link #read} gives it; nothing if unlisted.
   */
  public Review show(String file) {
    if (!files.contains(file)) {
      return this;
    }
    return new Review(
        session,
        files,
        Optional.of(file),
        Optional.empty(),
        true,
        selected,
        message,
        spot,
        comments,
        error,
        assist);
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
        comments,
        Optional.empty(),
        assist);
  }

  /** The files {@code listed} left: the ones still changed on disk, in their own order. */
  public Review listed(List<String> listed) {
    return new Review(
        session, listed, shown, patch, loading, selected, message, spot, comments, error, assist);
  }

  /** Waiting for an answer to what was asked, so nothing more is asked until it comes. */
  public Review sent() {
    return loading
        ? this
        : new Review(
            session, files, shown, patch, true, selected, message, spot, comments, error, assist);
  }

  /** What failed, {@code why}, as the panel says it; nothing is loading any more. */
  public Review failed(String why) {
    return new Review(
        session,
        files,
        shown,
        patch,
        false,
        selected,
        message,
        spot,
        comments,
        Optional.of(why),
        assist);
  }

  /** This, with {@code next} as what the model is asked to write. */
  public Review assist(Assist next) {
    return next.equals(assist)
        ? this
        : new Review(
            session, files, shown, patch, loading, selected, message, spot, comments, error, next);
  }

  /**
   * What the model's answer said went wrong, {@code why}, as the panel says it; what is loading
   * stays loading.
   */
  public Review said(String why) {
    return new Review(
        session,
        files,
        shown,
        patch,
        loading,
        selected,
        message,
        spot,
        comments,
        Optional.of(why),
        assist);
  }

  /** {@code text} as the commit message. */
  public Review typed(String text) {
    return text.equals(message)
        ? this
        : new Review(
            session, files, shown, patch, loading, selected, text, spot, comments, error, assist);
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
    return new Review(
        session, files, shown, patch, loading, next, message, spot, comments, error, assist);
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
        comments,
        error,
        assist);
  }

  /** {@code at} picked in the shown diff; nothing when it does not lie inside it. */
  public Review spot(Spot at) {
    if (patch.isEmpty() || !inside(at, patch.get())) {
      return this;
    }
    return new Review(
        session,
        files,
        shown,
        patch,
        loading,
        selected,
        message,
        Optional.of(at),
        comments,
        error,
        assist);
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

  /** The comments on {@code file}, in the order they are kept in. */
  public List<Comment> comments(String file) {
    var out = new ArrayList<Comment>();
    for (var comment : comments) {
      if (comment.path().equals(file)) {
        out.add(comment);
      }
    }
    return List.copyOf(out);
  }

  /** What {@code file}'s {@code at} says, or nothing when no comment is there. */
  public Optional<Comment> commentAt(String file, Spot at) {
    var wanted = new Comment(file, at, "said");
    for (var comment : comments) {
      if (comment.at(wanted)) {
        return Optional.of(comment);
      }
    }
    return Optional.empty();
  }

  /**
   * {@code text} as the comment on the shown file's picked spot, replacing what was there; blank
   * text takes the comment away. Nothing is picked, so nothing is written, without a spot.
   */
  public Review comment(String text) {
    if (shown.isEmpty() || spot.isEmpty()) {
      return this;
    }
    var file = shown.get();
    var at = spot.get();
    var next = new ArrayList<>(comments);
    next.removeIf(existing -> existing.path().equals(file) && existing.spot().equals(at));
    if (!text.isBlank()) {
      next.add(new Comment(file, at, text, patch.map(p -> Comment.place(p, at)).orElse("")));
    }
    return new Review(
        session, files, shown, patch, loading, selected, message, spot, next, error, assist);
  }

  /**
   * What the commit says: the message, then the comments written, each as {@code path:line — text}
   * under a line that names them, so the commit carries the review.
   */
  public String commitMessage() {
    if (comments.isEmpty()) {
      return message;
    }
    var said = new StringBuilder(message.strip());
    if (!said.isEmpty()) {
      said.append("\n\n");
    }
    said.append("Reviewed:\n");
    for (var comment : comments) {
      said.append("\n- ")
          .append(comment.path())
          .append(':')
          .append(comment.spot().hunk() + 1)
          .append(comment.spot().line() < 0 ? "" : "." + (comment.spot().line() + 1))
          .append(" — ")
          .append(comment.text());
    }
    return said.append('\n').toString();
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

  /** {@code comments} in the order they are kept in, each place once: the last said of it wins. */
  private static List<Comment> sorted(List<Comment> comments) {
    var out = new ArrayList<Comment>(comments.size());
    for (var comment : comments) {
      out.removeIf(existing -> existing.at(comment));
      out.add(comment);
    }
    out.sort(Comment.ORDER);
    return out;
  }
}
