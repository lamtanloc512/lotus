package lotus.pad.agent;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.api.Viewport;
import lotus.git.Gutter;
import lotus.pad.files.Disk;

/**
 * The files one session has open in the Agent view's right-hand panel, as small tabs beside the
 * panel's Overview and Timeline, which of them is shown, and which of the Timeline's tasks are
 * folded. Value type: immutable, every operation a pure function.
 *
 * <p>The list is bounded by {@link #MAX}: opening a file past it closes the one shown least
 * recently (never the one just opened). A file is in the list once: opening an open file shows it.
 * The strip keeps its order, so a tab does not move when it is chosen.
 *
 * @param tabs the open files, in the order they were opened
 * @param shown the path of the shown file; empty while the panel shows its Overview or Timeline
 * @param clock how many times a file was shown; each tab remembers the last time it was
 * @param blurs how many times the user asked to leave the viewer for the composer (the viewer's
 *     editor is made again each time, which hands the focus back, and takes its place from {@link
 *     Tab#view})
 * @param timeline whether the panel shows its Timeline rather than its Overview while no file is
 *     shown
 * @param folded the keys of the Timeline's tasks whose sub-steps are folded, at most {@link
 *     #FOLDS}, the latest last
 */
public record FilePreview(
    List<Tab> tabs,
    Optional<String> shown,
    int clock,
    int blurs,
    boolean timeline,
    List<String> folded) {

  /** The most files open at once. */
  public static final int MAX = 8;

  /** The most folded tasks remembered; folding one more forgets the one folded first. */
  public static final int FOLDS = 64;

  /** Nothing open: the panel shows its overview. */
  public static final FilePreview EMPTY =
      new FilePreview(List.of(), Optional.empty(), 0, 0, false, List.of());

  public FilePreview {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    folded = List.copyOf(folded);
  }

  /** What a tab shows of its file. */
  public enum Mode {
    /** The file's current text, its changed lines marked in the gutter. */
    FILE,
    /** What the session changed in it, hunk by hunk. */
    DIFF
  }

  /** What was read of a file. */
  public sealed interface Body permits Loading, Read, Missing, Failed {}

  /** The read has not come back yet. */
  public record Loading() implements Body {}

  /**
   * What the file held when it was read: text, a picture or something else, and for text the lines
   * the session changed, as the gutter marks them (worked out where the file was read, never in a
   * view).
   */
  public record Read(Disk.Contents contents, List<Gutter.Mark> marks) implements Body {
    public Read {
      Objects.requireNonNull(contents, "contents");
      marks = List.copyOf(marks);
    }
  }

  /** The file is not there (any more). */
  public record Missing() implements Body {}

  /** The file could not be read. */
  public record Failed(String reason) implements Body {
    public Failed {
      Objects.requireNonNull(reason, "reason");
    }
  }

  /**
   * One open file.
   *
   * @param path the file, relative to the session's folder, or absolute when it is outside it
   *     ({@link #key})
   * @param mode what it shows
   * @param body what was read of it
   * @param line the line (from 1) the tab was asked to reveal and mark, while it is marked
   * @param reveal how many times a line was asked for: the editor reveals each once
   * @param view where the user scrolled it to, so the editor can be made again in the same place
   * @param used {@link FilePreview#clock} when it was last shown
   */
  public record Tab(
      String path,
      Mode mode,
      Body body,
      Optional<Integer> line,
      int reveal,
      Optional<Viewport> view,
      int used) {
    public Tab {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(body, "body");
      Objects.requireNonNull(line, "line");
      Objects.requireNonNull(view, "view");
    }

    /** Its file's name. */
    public String name() {
      return path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    }

    private Tab with(Body b) {
      return new Tab(path, mode, b, line, reveal, view, used);
    }
  }

  /**
   * The key a file is open under: its path relative to {@code root}, or absolute when it is not in
   * it. Pure.
   */
  public static String key(Path root, String path) {
    var text = path.strip().replace('\\', '/');
    try {
      var file = root.resolve(text).toAbsolutePath().normalize();
      var base = root.toAbsolutePath().normalize();
      return file.startsWith(base) && !file.equals(base)
          ? base.relativize(file).toString().replace('\\', '/')
          : file.toString().replace('\\', '/');
    } catch (InvalidPathException e) {
      return text;
    }
  }

  /** The shown tab, if a file is shown. */
  public Optional<Tab> current() {
    return shown.flatMap(this::find);
  }

  public Optional<Tab> find(String path) {
    return tabs.stream().filter(t -> t.path().equals(path)).findFirst();
  }

  /** Whether the panel shows a file (and not its overview). */
  public boolean viewing() {
    return current().isPresent();
  }

  /**
   * {@code path} open and shown in {@code mode}, at {@code line} (from 1; 0 for none): added at the
   * end of the strip, or chosen if it is there, and then the tab shown least recently goes if there
   * are more than {@link #MAX}. A tab that is opened again reads again, so its body stays what it
   * was until the new read comes.
   */
  public FilePreview open(String path, Mode mode, int line) {
    int now = clock + 1;
    var list = new ArrayList<Tab>();
    boolean there = false;
    for (var t : tabs) {
      if (t.path().equals(path)) {
        there = true;
        list.add(
            new Tab(
                path,
                mode,
                t.body(),
                line > 0 ? Optional.of(line) : Optional.empty(),
                line > 0 ? t.reveal() + 1 : t.reveal(),
                t.view(),
                now));
      } else {
        list.add(t);
      }
    }
    if (!there) {
      list.add(
          new Tab(
              path,
              mode,
              new Loading(),
              line > 0 ? Optional.of(line) : Optional.empty(),
              line > 0 ? 1 : 0,
              Optional.empty(),
              now));
    }
    while (list.size() > MAX) {
      var oldest =
          list.stream()
              .filter(t -> !t.path().equals(path))
              .min(Comparator.comparingInt(Tab::used))
              .orElseThrow();
      list.remove(oldest);
    }
    return new FilePreview(list, Optional.of(path), now, blurs, timeline, folded);
  }

  /** The tab {@code path} shown (nothing changes when it is not open). */
  public FilePreview show(String path) {
    if (find(path).isEmpty()) {
      return this;
    }
    int now = clock + 1;
    var list =
        tabs.stream()
            .map(t ->
                t.path().equals(path)
                    ? new Tab(t.path(), t.mode(), t.body(), t.line(), t.reveal(), t.view(), now)
                    : t)
            .toList();
    return new FilePreview(list, Optional.of(path), now, blurs, timeline, folded);
  }

  /** The overview shown. */
  public FilePreview overview() {
    return new FilePreview(tabs, Optional.empty(), clock, blurs, false, folded);
  }

  /** The Timeline shown. */
  public FilePreview showTimeline() {
    return new FilePreview(tabs, Optional.empty(), clock, blurs, true, folded);
  }

  /** Whether the panel shows its Timeline: no file is shown and the Timeline was chosen. */
  public boolean showsTimeline() {
    return timeline && !viewing();
  }

  /**
   * The Timeline's task {@code key} folded, or opened if it was folded; past {@link #FOLDS} the
   * task folded first is forgotten, and so opened.
   */
  public FilePreview fold(String key) {
    var list = new ArrayList<>(folded);
    if (!list.remove(key)) {
      list.add(key);
      while (list.size() > FOLDS) {
        list.removeFirst();
      }
    }
    return new FilePreview(tabs, shown, clock, blurs, timeline, list);
  }

  /** Whether there is nothing to keep: no file open, the Overview chosen and no task folded. */
  public boolean idle() {
    return tabs.isEmpty() && !timeline && folded.isEmpty();
  }

  /**
   * {@code path} closed; if it was shown, the tab before it is (the one after it for the first),
   * else the overview.
   */
  public FilePreview close(String path) {
    int at = -1;
    for (int i = 0; i < tabs.size(); i++) {
      if (tabs.get(i).path().equals(path)) {
        at = i;
      }
    }
    if (at < 0) {
      return this;
    }
    var list = new ArrayList<>(tabs);
    list.remove(at);
    Optional<String> next =
        !shown.equals(Optional.of(path))
            ? shown
            : list.isEmpty() ? Optional.empty() : Optional.of(list.get(Math.max(0, at - 1)).path());
    return new FilePreview(list, next, clock, blurs, timeline, folded);
  }

  /** {@code path} shown as {@code mode}. */
  public FilePreview mode(String path, Mode mode) {
    return map(
        path, t -> new Tab(t.path(), mode, t.body(), t.line(), t.reveal(), t.view(), t.used()));
  }

  /** What was read of {@code path}. */
  public FilePreview read(String path, Body body) {
    return map(path, t -> t.body().equals(body) ? t : t.with(body));
  }

  /** {@code path}'s editor is scrolled to {@code view}. */
  public FilePreview viewed(String path, Viewport view) {
    return map(
        path,
        t ->
            new Tab(
                t.path(), t.mode(), t.body(), t.line(), t.reveal(), Optional.of(view), t.used()));
  }

  /**
   * The mark on {@code path}'s line is taken off, if it is still the one asked for the {@code
   * reveal}th time.
   */
  public FilePreview unmarked(String path, int reveal) {
    return map(
        path,
        t ->
            t.reveal() == reveal
                ? new Tab(
                    t.path(), t.mode(), t.body(), Optional.empty(), t.reveal(), t.view(), t.used())
                : t);
  }

  /** The user left the viewer for the composer. */
  public FilePreview blurred() {
    return new FilePreview(tabs, shown, clock, blurs + 1, timeline, folded);
  }

  private FilePreview map(String path, UnaryOperator<Tab> change) {
    if (find(path).isEmpty()) {
      return this;
    }
    var list = tabs.stream().map(t -> t.path().equals(path) ? change.apply(t) : t).toList();
    return list.equals(tabs) ? this : new FilePreview(list, shown, clock, blurs, timeline, folded);
  }
}
