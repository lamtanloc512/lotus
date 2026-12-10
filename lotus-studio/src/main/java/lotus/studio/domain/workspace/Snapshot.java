package lotus.studio.domain.workspace;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Result;
import lotus.api.Viewport;

/**
 * A folder's window as it was left, kept for the next launch on that folder: its tabs with their
 * carets and scroll, the tab shown, the unfolded folders and the panels. Written as text ({@link
 * #encode}, {@link #decode}).
 *
 * <p>Laws: {@code decode(encode(w))} is {@code w}; decoding any text gives a snapshot or an error,
 * never an exception. Value type.
 *
 * @param tabs the open files, left to right
 * @param shown the file shown, if any
 * @param unfolded the folders unfolded in the folder panel
 * @param terminal whether the terminal panel was open
 * @param height the terminal panel's height
 * @param search whether the sidebar showed the Search page
 */
public record Snapshot(
    List<FileTab> tabs,
    Optional<Path> shown,
    Set<Path> unfolded,
    boolean terminal,
    float height,
    boolean search) {

  /** The first line of a workspace file: its format and version. */
  public static final String HEADER = "lotus-studio-workspace 1";

  public Snapshot {
    tabs = List.copyOf(tabs);
    Objects.requireNonNull(shown, "shown");
    unfolded = Set.copyOf(new LinkedHashSet<>(unfolded));
    if (!Float.isFinite(height) || height < 0) {
      throw new IllegalArgumentException("not a height: " + height);
    }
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
   * <height>}; {@code search <shown>}. A path is the rest of its line, escaped ({@link Lines}).
   * Pure.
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
    return out.toString();
  }

  /** The snapshot {@code text} holds; an error, never an exception, for text that is not one. */
  public static Result<Snapshot> decode(String text) {
    if (!text.startsWith(HEADER + "\n")) {
      return Result.err("not a workspace file");
    }
    var tabs = new ArrayList<FileTab>();
    Optional<Path> shown = Optional.empty();
    var unfolded = new LinkedHashSet<Path>();
    boolean terminal = false;
    float height = 0;
    boolean search = false;
    var lines = text.substring(HEADER.length() + 1).split("\n", -1);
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
          default -> {
            return Result.err("not a line of a workspace: " + line);
          }
        }
      }
      return Result.ok(new Snapshot(tabs, shown, unfolded, terminal, height, search));
    } catch (IllegalArgumentException e) {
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
