package lotus.studio.domain.merges;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.agent.FileChange;
import lotus.api.Rope;
import lotus.git.Conflicts;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.ConflictView;
import lotus.studio.domain.git.Hunks;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.search.FindRules;

/**
 * Merge conflicts shown where they are (ADR 0117), as pure rules: the conflict regions of an open
 * document ({@link Conflicts#regions}), the region at a line, the text once a region is accepted,
 * the comparison of a region's two sides, and the next or previous region from the caret.
 *
 * <p>The regions of a text are worked out once per text and kept by document ({@link #of}): a new
 * version of a document's text is compared with the last one kept, and when the edit touched no
 * marker line the regions are moved rather than read again ({@link Conflicts#follow}), so a
 * keystroke costs the lines it touched, not the file. Pure from outside.
 *
 * <p>Laws ({@code MergesLawsTest}): the regions kept for a document are those of its text, after
 * any run of edits, and the same list while the text is the same instance.
 */
public final class Merges {

  private Merges() {}

  /** How many documents' regions are kept. */
  public static final int KEPT = 64;

  /** The last text of a document whose regions were worked out, and them. */
  private record Kept(Rope text, List<Conflicts.Region> regions) {}

  private static final Map<Path, Kept> KEPT_BY_DOC =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Path, Kept> eldest) {
          return size() > KEPT;
        }
      };

  /** The conflicts in {@code d}'s text, in order. */
  public static List<Conflicts.Region> of(Tab.Doc d) {
    return of(d.file(), d.text());
  }

  /**
   * The conflicts in {@code text}, the text of the document of {@code file}: the same list while
   * the text is the same instance, followed from the document's last text when it is another. Law:
   * the answer is {@link Conflicts#regions}{@code (text)}.
   */
  public static List<Conflicts.Region> of(Path file, Rope text) {
    Kept last;
    synchronized (KEPT_BY_DOC) {
      last = KEPT_BY_DOC.get(file);
    }
    if (last != null && last.text() == text) {
      return last.regions();
    }
    List<Conflicts.Region> regions;
    if (last == null) {
      regions = Conflicts.regions(text);
    } else {
      var before = last.text();
      int prefix = before.commonPrefix(text);
      int suffix =
          Math.min(before.commonSuffix(text), Math.min(before.length(), text.length()) - prefix);
      regions =
          Conflicts.follow(
              last.regions(),
              before,
              text,
              prefix,
              before.length() - suffix,
              text.length() - suffix);
    }
    synchronized (KEPT_BY_DOC) {
      KEPT_BY_DOC.put(file, new Kept(text, regions));
    }
    return regions;
  }

  /** The region of {@code regions} that starts on line {@code line}. */
  public static Optional<Conflicts.Region> starting(List<Conflicts.Region> regions, int line) {
    for (var r : regions) {
      if (r.whole().from() == line) {
        return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  /** The region whose lines hold {@code line}, from 0. */
  public static Optional<Conflicts.Region> at(List<Conflicts.Region> regions, int line) {
    for (var r : regions) {
      if (r.holds(line)) {
        return Optional.of(r);
      }
    }
    return Optional.empty();
  }

  /** The region of {@code d} its caret is in. */
  public static Optional<Conflicts.Region> atCaret(Tab.Doc d) {
    return at(of(d), Math.max(0, d.caret().line() - 1));
  }

  /** Whether {@code d} may not be changed, so its regions get no buttons and refuse accepting. */
  public static boolean readOnly(Studio s, Tab.Doc d) {
    return !d.untitled() && EditorRules.readOnly(d.file(), s.folder().facts());
  }

  /** {@code text} with region {@code r} replaced by its resolution by {@code how}. */
  public static Rope accepted(Rope text, Conflicts.Region r, Conflicts.Choice how) {
    return text.replace(
        r.whole().start(), r.whole().end(), Rope.of(Conflicts.resolution(text, r, how)));
  }

  /** What the status line says once a region is resolved by {@code how}. */
  public static String accepted(Conflicts.Choice how) {
    return switch (how) {
      case OURS -> "Accepted the current change";
      case THEIRS -> "Accepted the incoming change";
      case BOTH -> "Accepted both changes";
    };
  }

  /**
   * {@code msg} when the file shown has conflicts ({@code atCaret}: one at the caret), for the
   * command palette, which offers only what does something now.
   */
  public static Optional<Message> command(Studio s, Message msg, boolean atCaret) {
    return FindRules.doc(s)
        .filter(d -> atCaret ? atCaret(d).isPresent() : !of(d).isEmpty())
        .map(_ -> msg);
  }

  /**
   * Region {@code r} of {@code d}'s text compared: the current change against the incoming one,
   * each side labelled as its marker line names it ({@code ours} and {@code theirs} when it names
   * nothing), the file named relative to {@code root} when it is inside.
   */
  public static ConflictView compared(Optional<Path> root, Tab.Doc d, Conflicts.Region r) {
    var text = d.text();
    var ours = text.subSequence(r.ours().span().start(), r.ours().span().end()).toString();
    var theirs = text.subSequence(r.theirs().span().start(), r.theirs().span().end()).toString();
    var path = d.untitled() ? d.name() : shown(root, d.file());
    return new ConflictView(
        new FileChange(path, ours, theirs),
        r.ours().label().isEmpty() ? "ours" : r.ours().label(),
        r.theirs().label().isEmpty() ? "theirs" : r.theirs().label());
  }

  /** {@code file} as the dialog names it: relative to the folder when it is inside. */
  private static String shown(Optional<Path> root, Path file) {
    return root.filter(file::startsWith)
        .map(r -> r.relativize(file).toString().replace('\\', '/'))
        .orElse(file.toString());
  }

  /**
   * Where Go to Next (or Previous) Conflict goes in {@code d}: the first line of the region after
   * the caret (or before it), going round at the end; empty when it has none.
   */
  public static Optional<Lsp.Pos> hop(Tab.Doc d, boolean next) {
    var starts = new ArrayList<Lsp.Pos>();
    for (var r : of(d)) {
      starts.add(new Lsp.Pos(r.whole().from(), 0));
    }
    var caret = new Lsp.Pos(Math.max(0, d.caret().line() - 1), Math.max(0, d.caret().column() - 1));
    return Hunks.around(starts, caret, next);
  }
}
