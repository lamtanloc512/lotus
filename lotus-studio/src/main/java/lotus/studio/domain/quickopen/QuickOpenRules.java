package lotus.studio.domain.quickopen;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import lotus.studio.domain.Studio;

/**
 * Go to File's pure rules: what it lists, the chosen row, and how the index and the files shown
 * lately are kept.
 *
 * <p>Laws ({@code QuickOpenHandlerTest}): with text typed the rows are the index's best matches
 * ({@link Fuzzy}); with none, the files shown lately that are under the folder come first, the one
 * shown now last, then the rest of the index; the chosen row stays in the list; typing more narrows
 * what was matched, and gives what matching the whole index gives.
 */
public final class QuickOpenRules {

  private QuickOpenRules() {}

  /** The rows listed in {@code s}; none while closed. */
  public static List<Path> hits(Studio s) {
    var q = s.quickOpen();
    if (q.finder().isEmpty()) {
      return List.of();
    }
    var finder = q.finder().get();
    if (!finder.query().isEmpty()) {
      return finder.found();
    }
    var root = s.folder().root();
    var first = new LinkedHashSet<Path>();
    for (var p : q.recent()) {
      if (root.filter(p::startsWith).isPresent()) {
        first.add(p);
      }
    }
    s.editors().shown().filter(first::remove).ifPresent(first::add);
    var out = new ArrayList<>(first);
    for (var p : finder.found()) {
      if (out.size() >= QuickOpen.MAX) {
        break;
      }
      if (!first.contains(p)) {
        out.add(p);
      }
    }
    return out.size() > QuickOpen.MAX ? List.copyOf(out.subList(0, QuickOpen.MAX)) : out;
  }

  /** {@code s} with the field open and empty; the same state when it is open. */
  public static Studio show(Studio s) {
    var q = s.quickOpen();
    return q.finder().isPresent()
        ? s
        : s.quickOpen(q.finder(Optional.of(find(q.index(), "", Optional.empty()))));
  }

  /** The field holds {@code raw} (line breaks dropped), the first row chosen. */
  public static Studio typed(Studio s, String raw) {
    var text = raw.replace("\n", "").replace("\r", "");
    var q = s.quickOpen();
    return q.finder()
        .filter(f -> !f.typed().equals(text))
        .map(f -> s.quickOpen(q.finder(Optional.of(find(q.index(), text, Optional.of(f))))))
        .orElse(s);
  }

  /** The chosen row moved by {@code delta}, wrapping round; nothing when no row is listed. */
  public static Studio move(Studio s, int delta) {
    var q = s.quickOpen();
    int n = hits(s).size();
    if (q.finder().isEmpty() || n == 0) {
      return s;
    }
    var f = q.finder().get();
    return s.quickOpen(q.finder(Optional.of(f.selected(Math.floorMod(f.selected() + delta, n)))));
  }

  /** The chosen row's file, while open and listing one. */
  public static Optional<Path> chosen(Studio s) {
    var hits = hits(s);
    return s.quickOpen()
        .finder()
        .filter(f -> !hits.isEmpty())
        .map(f -> hits.get(Math.clamp(f.selected(), 0, hits.size() - 1)));
  }

  /** {@code s} with the field closed. */
  public static Studio close(Studio s) {
    return s.quickOpen(s.quickOpen().finder(Optional.empty()));
  }

  /**
   * {@code s} with {@code files}, walked from {@code root} up to {@code limit}, as its index, less
   * what {@code file_scan_exclusions} leaves out, the open field matched again; the same state when
   * another folder is open now.
   *
   * <p>Law: no file of the index is one the folder panel's exclusions leave out.
   */
  public static Studio indexed(Studio s, Path root, List<Path> files, int limit) {
    if (s.folder().root().filter(root::equals).isEmpty()) {
      return s;
    }
    var display = s.folder().panel().display();
    var kept = files.stream().filter(p -> !display.excluded(root, p)).toList();
    var index = Optional.of(FileIndex.of(root, kept, limit));
    var q = s.quickOpen().index(index);
    return s.quickOpen(q.finder(q.finder().map(f -> find(index, f.typed(), Optional.empty()))));
  }

  /** {@code s} without an index of another folder than the one open. */
  public static Studio forget(Studio s) {
    var q = s.quickOpen();
    var root = s.folder().root();
    return q.index().filter(i -> root.filter(i.root()::equals).isEmpty()).isPresent()
        ? s.quickOpen(q.index(Optional.empty()))
        : s;
  }

  /**
   * The recent files after {@code file}'s tab was shown: it first, once, at most {@link
   * QuickOpen#RECENT} kept.
   */
  public static List<Path> shown(List<Path> recent, Path file) {
    var out = new ArrayList<Path>();
    out.add(file);
    recent.stream().filter(p -> !p.equals(file)).limit(QuickOpen.RECENT - 1).forEach(out::add);
    return List.copyOf(out);
  }

  /**
   * The finder for {@code typed} over {@code index}: the matches of {@code before} narrowed when
   * its query starts the new one, else the whole index matched; the first row chosen.
   */
  static Finder find(Optional<FileIndex> index, String typed, Optional<Finder> before) {
    var q = Fuzzy.query(typed);
    var all = index.map(FileIndex::files).orElse(List.of());
    var from =
        before
            .filter(b -> !b.query().isEmpty() && q.startsWith(b.query()))
            .map(Finder::matched)
            .orElse(all);
    var matched = Fuzzy.filter(from, q);
    return new Finder(typed, 0, q, matched, Fuzzy.ranked(matched, q, QuickOpen.MAX));
  }
}
