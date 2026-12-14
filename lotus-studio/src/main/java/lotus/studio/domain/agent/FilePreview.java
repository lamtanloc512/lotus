package lotus.studio.domain.agent;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.git.Gutter;
import lotus.studio.domain.editor.Contents;

/**
 * The files one session has open in the Agent view's right-hand panel, as tabs after the panel's
 * Overview and Timeline, and which of them is shown (ADR 0140). Value type: immutable, every
 * operation pure.
 *
 * <p>Laws ({@code FilePreviewLawsTest}): a file is in the strip once, so opening an open file shows
 * it and adds nothing; the strip keeps its order, so a tab never moves when it is shown; it holds
 * at most {@link #MAX} files, and opening one past that closes the one shown least recently, never
 * the one opened; closing the shown tab shows the one before it (the one after it for the first),
 * and closing the last shows the Overview again; the shown file is always one of the tabs.
 *
 * @param tabs the open files, in the order they were opened
 * @param shown the shown file's {@link Tab#path}; empty while the panel shows its Overview or
 *     Timeline
 * @param clock how many times a file was shown; each tab keeps the last time it was
 */
public record FilePreview(List<Tab> tabs, Optional<String> shown, int clock) {

  /** The most files open at once. */
  public static final int MAX = 8;

  /** Nothing open: the panel shows its Overview or Timeline. */
  public static final FilePreview EMPTY = new FilePreview(List.of(), Optional.empty(), 0);

  public FilePreview {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    var name = shown.orElse(null);
    if (name != null && tabs.stream().noneMatch(t -> t.path().equals(name))) {
      shown = Optional.empty();
    }
  }

  /** What a tab shows of its file. */
  public enum Mode {
    /** The file's text as it is now, the lines the session changed marked in the gutter. */
    FILE,
    /** What the session changed in it, hunk by hunk. */
    DIFF
  }

  /** What was read of a file. */
  public sealed interface Body permits Loading, Read, Missing, Failed {}

  /** The read has not come back yet. */
  public record Loading() implements Body {}

  /**
   * What the file held when it was read, and for text the lines the session changed, worked out
   * when the read came back and never in a view.
   */
  public record Read(Contents contents, List<Gutter.Mark> marks) implements Body {
    public Read {
      Objects.requireNonNull(contents, "contents");
      marks = List.copyOf(marks);
    }
  }

  /** The file is not on disk: the session deleted it, or it went away since. */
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
   * @param path the file, relative to the folder the session works in, or absolute when it is
   *     outside it ({@link #key})
   * @param mode what it shows
   * @param body what was read of it
   * @param used {@link FilePreview#clock} when it was last shown
   */
  public record Tab(String path, Mode mode, Body body, int used) {
    public Tab {
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(mode, "mode");
      Objects.requireNonNull(body, "body");
    }

    /** Its file's name. */
    public String name() {
      return path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    }
  }

  /**
   * The key a file is open under: {@code path} relative to {@code root}, with {@code /}, or
   * absolute when it is not inside it.
   */
  public static String key(Optional<Path> root, String path) {
    var text = path.strip().replace('\\', '/');
    if (root.isEmpty()) {
      return text;
    }
    try {
      var base = root.get().toAbsolutePath().normalize();
      var file = base.resolve(text).normalize();
      return file.startsWith(base) && !file.equals(base)
          ? base.relativize(file).toString().replace('\\', '/')
          : file.toString().replace('\\', '/');
    } catch (InvalidPathException e) {
      return text;
    }
  }

  /** What session {@code s} changed in the file open under {@code key}, if it changed it. */
  public static Optional<FileChange> change(Session s, Optional<Path> root, String key) {
    var exact = s.changes().get(key);
    if (exact != null) {
      return Optional.of(exact);
    }
    for (Map.Entry<String, FileChange> e : s.changes().entrySet()) {
      if (key(root, e.getKey()).equals(key)) {
        return Optional.of(e.getValue());
      }
    }
    return Optional.empty();
  }

  /** The shown tab, if a file is shown. */
  public Optional<Tab> current() {
    return shown.flatMap(this::find);
  }

  /** The tab of {@code path}, if it is open. */
  public Optional<Tab> find(String path) {
    for (var t : tabs) {
      if (t.path().equals(path)) {
        return Optional.of(t);
      }
    }
    return Optional.empty();
  }

  /** Whether the panel shows a file rather than its Overview or Timeline. */
  public boolean viewing() {
    return shown.isPresent();
  }

  /**
   * {@code path} open and shown in {@code mode}: added at the end of the strip, or shown where it
   * is; then, past {@link #MAX}, the tab shown least recently closes. A tab opened again keeps what
   * it read until the next read comes back.
   */
  public FilePreview open(String path, Mode mode) {
    int now = clock + 1;
    var list = new ArrayList<Tab>(tabs.size() + 1);
    boolean there = false;
    for (var t : tabs) {
      if (t.path().equals(path)) {
        there = true;
        list.add(new Tab(path, mode, t.body(), now));
      } else {
        list.add(t);
      }
    }
    if (!there) {
      list.add(new Tab(path, mode, new Loading(), now));
    }
    while (list.size() > MAX) {
      Tab oldest = null;
      for (var t : list) {
        if (!t.path().equals(path) && (oldest == null || t.used() < oldest.used())) {
          oldest = t;
        }
      }
      list.remove(oldest);
    }
    return new FilePreview(list, Optional.of(path), now);
  }

  /** The tab of {@code path} shown; as is when it is not open. */
  public FilePreview show(String path) {
    if (find(path).isEmpty()) {
      return this;
    }
    int now = clock + 1;
    var list = new ArrayList<Tab>(tabs.size());
    for (var t : tabs) {
      list.add(t.path().equals(path) ? new Tab(t.path(), t.mode(), t.body(), now) : t);
    }
    return new FilePreview(list, Optional.of(path), now);
  }

  /** No file shown: the panel shows its Overview or Timeline, the tabs staying open. */
  public FilePreview overview() {
    return shown.isEmpty() ? this : new FilePreview(tabs, Optional.empty(), clock);
  }

  /**
   * {@code path} closed; if it was shown, the tab before it is shown (the one after it for the
   * first), and with no tab left the Overview.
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
    return new FilePreview(list, next, clock);
  }

  /** The shown tab closed, as {@link #close}; as is when no file is shown. */
  public FilePreview closeShown() {
    return shown.map(this::close).orElse(this);
  }

  /** {@code path} shown as {@code mode}. */
  public FilePreview mode(String path, Mode mode) {
    return map(path, t -> t.mode() == mode ? t : new Tab(t.path(), mode, t.body(), t.used()));
  }

  /** What was read of {@code path}. */
  public FilePreview read(String path, Body body) {
    return map(path, t -> t.body().equals(body) ? t : new Tab(t.path(), t.mode(), body, t.used()));
  }

  private FilePreview map(String path, UnaryOperator<Tab> change) {
    boolean changed = false;
    var list = new ArrayList<Tab>(tabs.size());
    for (var t : tabs) {
      var next = t.path().equals(path) ? change.apply(t) : t;
      changed |= next != t;
      list.add(next);
    }
    return changed ? new FilePreview(list, shown, clock) : this;
  }
}
