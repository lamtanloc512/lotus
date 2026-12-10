package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import lotus.api.Axis;
import lotus.api.Result;
import lotus.api.Viewport;
import lotus.studio.domain.editor.Panes;

/**
 * A folder's window as it was left, kept for the next launch on that folder: its tabs with their
 * carets and scroll, the tab shown, the unfolded folders, the panels, the split panes and the
 * terminals' shells. Written as text ({@link #encode}, {@link #decode}).
 *
 * <p>Laws: {@code decode(encode(w))} is {@code w}; decoding any text gives a snapshot or an error,
 * never an exception; a file of version 1, which knew no panes, and of version 2, which knew no
 * shells, and of version 3, which knew no sidebar width, still read, with none. Value type.
 *
 * @param tabs the open files, left to right
 * @param shown the file shown, if any
 * @param unfolded the folders unfolded in the folder panel
 * @param terminal whether the terminal panel was open
 * @param height the terminal panel's height
 * @param search whether the sidebar showed the Search page
 * @param panes how the editor was split, when it was; its panes hold only files of {@code tabs}
 * @param shells the folders the terminal panel's shells ran in, in order, empty for the home
 *     folder; a task's terminal is not kept
 * @param shell the shell the panel showed, a place in {@code shells}, or -1
 * @param sidebar the sidebar's width, or 0 when it was not kept
 */
public record Snapshot(
    List<FileTab> tabs,
    Optional<Path> shown,
    Set<Path> unfolded,
    boolean terminal,
    float height,
    boolean search,
    Optional<Panes> panes,
    List<Optional<Path>> shells,
    int shell,
    int sidebar) {

  /** The first line of a workspace file: its format and version. */
  public static final String HEADER = "lotus-studio-workspace 4";

  /** The first line of a workspace file written before the sidebar's width was kept. */
  public static final String HEADER_3 = "lotus-studio-workspace 3";

  /** The first line of a workspace file written before the shells were kept. */
  public static final String HEADER_2 = "lotus-studio-workspace 2";

  /** The first line of a workspace file written before the panes were kept. */
  public static final String HEADER_1 = "lotus-studio-workspace 1";

  public Snapshot {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    unfolded = Set.copyOf(new LinkedHashSet<>(unfolded));
    if (!Float.isFinite(height) || height < 0) {
      throw new IllegalArgumentException("not a height: " + height);
    }
    Objects.requireNonNull(panes, "panes");
    panes = panes.map(p -> p.dropping(Optional.empty()));
    shells = List.copyOf(shells);
    shell = Math.clamp(shell, shells.isEmpty() ? -1 : 0, shells.size() - 1);
    sidebar = Math.max(0, sidebar);
  }

  /** A window that kept no sidebar width. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes,
      List<Optional<Path>> shells,
      int shell) {
    this(tabs, shown, unfolded, terminal, height, search, panes, shells, shell, 0);
  }

  /** A window that kept no shells. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search,
      Optional<Panes> panes) {
    this(tabs, shown, unfolded, terminal, height, search, panes, List.of(), -1);
  }

  /** A window whose editor was not split. */
  public Snapshot(
      List<FileTab> tabs,
      Optional<Path> shown,
      Set<Path> unfolded,
      boolean terminal,
      float height,
      boolean search) {
    this(tabs, shown, unfolded, terminal, height, search, Optional.empty());
  }

  /**
   * This window with only the shells whose folder {@code there} holds (the home folder always), the
   * one shown kept when it stays, else the first.
   */
  public Snapshot shellsIn(Predicate<Path> there) {
    var kept = new ArrayList<Optional<Path>>();
    int shown = -1;
    for (int i = 0; i < shells.size(); i++) {
      var f = shells.get(i);
      if (f.isEmpty() || there.test(f.get())) {
        if (i == shell) {
          shown = kept.size();
        }
        kept.add(f);
      }
    }
    return kept.size() == shells.size()
        ? this
        : new Snapshot(
            tabs,
            shown(),
            unfolded,
            terminal,
            height,
            search,
            panes,
            kept,
            Math.max(shown, 0),
            sidebar);
  }

  /**
   * An open file: where its selection was and what of it was on screen. Value type.
   *
   * @param file the file
   * @param anchor where the selection started, an index into the text
   * @param caret where the caret was, an index into the text
   * @param view the line at its top and its closed folds
   */
  public record FileTab(Path file, int anchor, int caret, Viewport view) {
    public FileTab {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(view, "view");
      anchor = Math.max(0, anchor);
      caret = Math.max(0, caret);
    }
  }

  /**
   * {@code w} as text: the header, then a line per fact: {@code tab <anchor> <caret> <top> <folds,
   * or ->} then the path; {@code shown}, {@code unfolded} then a path; {@code terminal <open>
   * <height>}; {@code search <shown>}; then, when the editor was split, its panes, children before
   * their split: {@code pane <id> <shown> <tabs>} (the tabs by their place among the {@code tab}
   * lines, {@code -} for none), {@code split <id> <ROW|COLUMN> <ratio> <first> <second>}, and
   * {@code focus <id>}; the last pane or split written is the root; then a {@code shell} line per
   * shell, its folder or nothing for the home folder, and {@code shell-shown <place>} when there
   * are any; then {@code sidebar <width>} when it was kept. A path is the rest of its line, escaped
   * ({@link Lines}). Pure.
   */
  public static String encode(Snapshot w) {
    var out = new StringBuilder(HEADER).append('\n');
    for (var t : w.tabs()) {
      var folds = new StringBuilder();
      for (var f : t.view().folds()) {
        folds.append(folds.isEmpty() ? "" : ",").append(f);
      }
      out.append("tab ")
          .append(t.anchor())
          .append(' ')
          .append(t.caret())
          .append(' ')
          .append(t.view().top())
          .append(' ')
          .append(folds.isEmpty() ? "-" : folds)
          .append(' ')
          .append(Lines.escape(t.file().toString()))
          .append('\n');
    }
    w.shown().ifPresent(p -> out.append("shown ").append(Lines.escape(p.toString())).append('\n'));
    for (var p : w.unfolded()) {
      out.append("unfolded ").append(Lines.escape(p.toString())).append('\n');
    }
    out.append("terminal ").append(w.terminal()).append(' ').append(w.height()).append('\n');
    out.append("search ").append(w.search()).append('\n');
    w.panes()
        .ifPresent(p -> {
          var files = new ArrayList<Path>();
          for (var t : w.tabs()) {
            files.add(t.file());
          }
          write(p.root(), files, out);
          out.append("focus ").append(p.focused()).append('\n');
        });
    for (var f : w.shells()) {
      out.append("shell")
          .append(f.map(p -> " " + Lines.escape(p.toString())).orElse(""))
          .append('\n');
    }
    if (!w.shells().isEmpty()) {
      out.append("shell-shown ").append(w.shell()).append('\n');
    }
    if (w.sidebar() > 0) {
      out.append("sidebar ").append(w.sidebar()).append('\n');
    }
    return out.toString();
  }

  private static void write(Panes.Pane p, List<Path> files, StringBuilder out) {
    switch (p) {
      case Panes.Leaf l -> {
        var held = new StringBuilder();
        for (var f : l.tabs()) {
          int i = files.indexOf(f);
          if (i >= 0) {
            held.append(held.isEmpty() ? "" : ",").append(i);
          }
        }
        out.append("pane ")
            .append(l.id())
            .append(' ')
            .append(
                l.shown().map(files::indexOf).filter(i -> i >= 0).map(String::valueOf).orElse("-"))
            .append(' ')
            .append(held.isEmpty() ? "-" : held)
            .append('\n');
      }
      case Panes.Split sp -> {
        write(sp.first(), files, out);
        write(sp.second(), files, out);
        out.append("split ")
            .append(sp.id())
            .append(' ')
            .append(sp.axis().name())
            .append(' ')
            .append(sp.ratio())
            .append(' ')
            .append(sp.first().id())
            .append(' ')
            .append(sp.second().id())
            .append('\n');
      }
    }
  }

  /** The snapshot {@code text} holds; an error, never an exception, for text that is not one. */
  public static Result<Snapshot> decode(String text) {
    var header =
        text.startsWith(HEADER + "\n")
            ? HEADER
            : text.startsWith(HEADER_3 + "\n")
                ? HEADER_3
                : text.startsWith(HEADER_2 + "\n")
                    ? HEADER_2
                    : text.startsWith(HEADER_1 + "\n") ? HEADER_1 : "";
    if (header.isEmpty()) {
      return Result.err("not a workspace file");
    }
    var nodes = new HashMap<Integer, Panes.Pane>();
    Panes.Pane root = null;
    Integer focus = null;
    var tabs = new ArrayList<FileTab>();
    Optional<Path> shown = Optional.empty();
    var unfolded = new LinkedHashSet<Path>();
    boolean terminal = false;
    float height = 0;
    boolean search = false;
    var shells = new ArrayList<Optional<Path>>();
    int shell = -1;
    int sidebar = 0;
    var lines = text.substring(header.length() + 1).split("\n", -1);
    try {
      for (var line : lines) {
        if (line.isEmpty()) {
          continue;
        }
        int space = line.indexOf(' ');
        var kind = space < 0 ? line : line.substring(0, space);
        var rest = space < 0 ? "" : line.substring(space + 1);
        switch (kind) {
          case "tab" -> {
            var w = rest.split(" ", 5);
            if (w.length != 5) {
              return Result.err("not a tab's line: " + line);
            }
            var folds = new ArrayList<Integer>();
            if (!w[3].equals("-")) {
              for (var f : w[3].split(",")) {
                folds.add(Integer.parseInt(f));
              }
            }
            tabs.add(
                new FileTab(
                    path(w[4]),
                    Integer.parseInt(w[0]),
                    Integer.parseInt(w[1]),
                    new Viewport(Integer.parseInt(w[2]), folds)));
          }
          case "shown" -> shown = Optional.of(path(rest));
          case "unfolded" -> unfolded.add(path(rest));
          case "terminal" -> {
            var w = rest.split(" ");
            if (w.length != 2) {
              return Result.err("not a terminal's line: " + line);
            }
            terminal = Boolean.parseBoolean(w[0]);
            height = Float.parseFloat(w[1]);
          }
          case "search" -> search = Boolean.parseBoolean(rest);
          case "pane" -> {
            var w = rest.split(" ");
            if (w.length != 3 || header.equals(HEADER_1)) {
              return Result.err("not a pane's line: " + line);
            }
            int id = Integer.parseInt(w[0]);
            var held = new ArrayList<Path>();
            if (!w[2].equals("-")) {
              for (var i : w[2].split(",")) {
                held.add(tabs.get(Integer.parseInt(i)).file());
              }
            }
            Optional<Path> paneShown =
                w[1].equals("-")
                    ? Optional.empty()
                    : Optional.of(tabs.get(Integer.parseInt(w[1])).file());
            root = new Panes.Leaf(id, held, paneShown);
            if (nodes.put(id, root) != null) {
              return Result.err("two panes with one id: " + line);
            }
          }
          case "split" -> {
            var w = rest.split(" ");
            if (w.length != 5 || header.equals(HEADER_1)) {
              return Result.err("not a split's line: " + line);
            }
            int id = Integer.parseInt(w[0]);
            var first = nodes.remove(Integer.parseInt(w[3]));
            var second = nodes.remove(Integer.parseInt(w[4]));
            if (first == null || second == null || nodes.containsKey(id)) {
              return Result.err("not a split of two panes: " + line);
            }
            root = new Panes.Split(id, Axis.valueOf(w[1]), Float.parseFloat(w[2]), first, second);
            nodes.put(id, root);
          }
          case "focus" -> focus = Integer.parseInt(rest);
          case "shell" -> {
            if (!header.equals(HEADER) && !header.equals(HEADER_3)) {
              return Result.err("not a line of a workspace: " + line);
            }
            shells.add(rest.isEmpty() ? Optional.empty() : Optional.of(path(rest)));
          }
          case "shell-shown" -> {
            if (!header.equals(HEADER) && !header.equals(HEADER_3)) {
              return Result.err("not a line of a workspace: " + line);
            }
            shell = Integer.parseInt(rest);
          }
          case "sidebar" -> {
            if (!header.equals(HEADER)) {
              return Result.err("not a line of a workspace: " + line);
            }
            sidebar = Integer.parseInt(rest);
          }
          default -> {
            return Result.err("not a line of a workspace: " + line);
          }
        }
      }
      Optional<Panes> panes = Optional.empty();
      if (root != null) {
        if (nodes.size() != 1 || focus == null) {
          return Result.err("not a tree of panes");
        }
        panes = Optional.of(new Panes(root, focus));
      }
      return Result.ok(
          new Snapshot(
              tabs, shown, unfolded, terminal, height, search, panes, shells, shell, sidebar));
    } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
      return Result.err("not a workspace file: " + e.getMessage());
    }
  }

  private static Path path(String escaped) {
    var p = Lines.unescape(escaped);
    if (p.isEmpty()) {
      throw new IllegalArgumentException("an empty path");
    }
    return Path.of(p);
  }
}
