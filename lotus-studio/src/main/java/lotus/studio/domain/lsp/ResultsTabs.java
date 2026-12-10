package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Editors;
import lotus.studio.domain.editor.Tab;

/**
 * The results tabs among the editor's tabs: each stands for no file, so its {@link Tab#file} is a
 * relative stand-in path, {@code .results/<n>}; nothing on disk is read or written for it. The
 * Problems tab is the one of kind {@link References.Kind#PROBLEMS}. Pure functions.
 *
 * <p>Laws ({@code ResultsTabsLawsTest}): {@link #is} holds for every {@link #path} and for no
 * absolute path; {@link #next} names a path no tab has.
 */
public final class ResultsTabs {

  private ResultsTabs() {}

  private static final String FOLDER = ".results";

  /** How long the servers' problems rest before the Problems tab reads them again. */
  public static final Duration REST = Duration.ofMillis(300);

  /** The stand-in path of the results tab numbered {@code n}. */
  public static Path path(int n) {
    if (n < 1) {
      throw new IllegalArgumentException("a results tab's number starts at 1: " + n);
    }
    return Path.of(FOLDER, String.valueOf(n));
  }

  /** Whether {@code file} stands for a results tab rather than naming a file. */
  public static boolean is(Path file) {
    if (file.isAbsolute()
        || file.getNameCount() != 2
        || !file.getName(0).toString().equals(FOLDER)) {
      return false;
    }
    var n = file.getName(1).toString();
    return !n.isEmpty() && n.chars().allMatch(Character::isDigit);
  }

  /** The path for a new results tab among {@code tabs}: one past the highest number open. */
  public static Path next(List<Tab> tabs) {
    int n = 0;
    for (var t : tabs) {
      if (is(t.file())) {
        n = Math.max(n, Integer.parseInt(t.file().getName(1).toString()));
      }
    }
    return path(n + 1);
  }

  /** The results tab {@code file}, if open. */
  public static Optional<Tab.Results> find(Editors e, Path file) {
    return e.tab(file).filter(t -> t instanceof Tab.Results).map(t -> (Tab.Results) t);
  }

  /** The results tab the keys without a tab mean: the shown one, else the last open. */
  public static Optional<Tab.Results> newest(Editors e) {
    if (e.current().orElse(null) instanceof Tab.Results r) {
      return Optional.of(r);
    }
    Tab.Results last = null;
    for (var t : e.tabs()) {
      if (t instanceof Tab.Results r) {
        last = r;
      }
    }
    return Optional.ofNullable(last);
  }

  /** What the Problems tab answers. */
  public static References.Query problems(Path root) {
    return new References.Query(
        References.Kind.PROBLEMS, "problem", "Problems", "", root, new Lsp.Pos(0, 0));
  }

  /** The Problems tab, if it is open. */
  public static Optional<Tab.Results> problemsTab(Editors e) {
    return e.tabs().stream()
        .filter(
            t -> t instanceof Tab.Results r && r.view().query().kind() == References.Kind.PROBLEMS)
        .map(t -> (Tab.Results) t)
        .findFirst();
  }

  /** The folder paths are shown relative to: the open folder, else the file system's root. */
  public static Path root(Studio s) {
    return s.folder().root().orElse(Path.of("/"));
  }

  /** What the open text files hold, as they are edited. */
  public static Map<Path, String> openTexts(Studio s) {
    var open = new HashMap<Path, String>();
    for (var t : s.editors().tabs()) {
      if (t instanceof Tab.Doc d && d.file().isAbsolute()) {
        open.put(d.file(), d.text().toString());
      }
    }
    return open;
  }

  /** The name of the symbol the caret of {@code d} is in or at the end of, or {@code ""}. */
  public static String symbolAt(Tab.Doc d) {
    int caret = Math.clamp(d.caret().index(), 0, d.text().length());
    return d.text().slice(Lsp.wordStart(d.text(), caret), Lsp.wordEnd(d.text(), caret)).toString();
  }
}
