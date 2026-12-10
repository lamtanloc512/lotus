package lotus.studio.ui.git;

import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Ghost;
import lotus.api.GutterMark;
import lotus.api.Node;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.kit.Theme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.Repo;

/**
 * What git adds to the editor and the folder panel: the diff marks in the gutter, the caret line's
 * blame after its text, and the colour of a changed file's name. Pure view.
 *
 * <p>Cost: the marks are read from the state, never diffed here, and turned into the editor's marks
 * once per list of marks ({@link #bars}, kept by identity), so a frame costs the same at ten lines
 * and at a hundred thousand; the blame reads the caret's line from the text's line index.
 */
public final class GitMarks {

  private GitMarks() {}

  /** The last marks drawn, and what they were drawn as: the same list draws the same marks. */
  private record Drawn(List<Gutter.Mark> marks, Theme theme, List<GutterMark> bars) {}

  private static volatile Drawn last = new Drawn(List.of(), null, List.of());

  /** The marks to draw beside {@code d}'s lines, in the theme's colours. */
  public static List<GutterMark> bars(Studio s, Tab.Doc d, Theme t) {
    var marks = GitRules.marks(s.git(), d);
    if (marks.isEmpty()) {
      return List.of();
    }
    var drawn = last;
    if (drawn.marks() == marks && drawn.theme() == t) {
      return drawn.bars();
    }
    var out = new ArrayList<GutterMark>(marks.size());
    for (var mark : marks) {
      out.add(
          new GutterMark(
              mark.from(),
              mark.to(),
              switch (mark.kind()) {
                case ADDED -> t.success();
                case MODIFIED -> t.info();
                case REMOVED -> t.destructive();
              }));
    }
    var bars = List.copyOf(out);
    last = new Drawn(marks, t, bars);
    return bars;
  }

  /**
   * {@code editor} with the caret line's blame after its text, once known for this very text and
   * when nothing is selected: "Author, 2026-11-30 · subject".
   */
  public static Node.Editor<Message> blame(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Theme t) {
    if (!s.inUse().viewing().blame()
        || d.caret().selected() != 0
        || editor.assist().ghost().isPresent()) {
      return editor;
    }
    var commit = BlameRules.lineCommit(s.git(), d);
    var at = BlameRules.readAt(s.git(), d);
    if (commit.isEmpty() || at.isEmpty()) {
      return editor;
    }
    var text = d.text();
    int line = text.lineOf(Math.min(Math.max(d.caret().index(), 0), text.length()));
    int end = text.lineEnd(line);
    return editor.ghost(
        Optional.of(
            new Ghost(
                end,
                " ".repeat(BlameRules.PADDING)
                    + BlameRules.label(commit.get(), ZoneId.systemDefault()),
                t.mutedForeground().withAlpha(0.75))));
  }

  /** The tint of the file or folder at {@code path} in the panel, if git has one for it. */
  public static Optional<Git.Tint> tint(Optional<Repo> repo, Path path, boolean folder) {
    return repo.flatMap(r -> r.tint(path, folder));
  }

  /** How a name looks for {@code tint}: the theme's colour for it. */
  public static Color color(Git.Tint tint, Theme t) {
    return switch (tint) {
      case CLEAN -> t.foreground();
      case IGNORED -> t.mutedForeground().withAlpha(0.7);
      case UNTRACKED, ADDED -> t.success();
      case RENAMED -> t.info();
      case DELETED, CONFLICTED -> t.destructive();
      case MODIFIED -> t.warning();
    };
  }
}
