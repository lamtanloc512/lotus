package lotus.studio.ui.git;

import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import lotus.api.Border;
import lotus.api.Color;
import lotus.api.Ghost;
import lotus.api.GutterMark;
import lotus.api.InlineBlock;
import lotus.api.LineTint;
import lotus.api.Node;
import lotus.api.Rope;
import lotus.api.Style;
import lotus.git.Git;
import lotus.git.Gutter;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.BlameRules;
import lotus.studio.domain.git.GitRules;
import lotus.studio.domain.git.HunkMessage;
import lotus.studio.domain.git.Hunks;
import lotus.studio.domain.git.Repo;
import lotus.studio.domain.menus.MenuMessage;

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
    var o = s.inUse().options();
    if (o.bool("git.disable_git") || o.text("git.git_gutter").equals("hide")) {
      return List.of();
    }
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
   * when nothing is selected and the caret rested on its line for the blame's delay: "Author,
   * 2026-11-30 · subject".
   */
  public static Node.Editor<Message> blame(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Theme t) {
    var o = s.inUse().options();
    if (!s.inUse().viewing().blame()
        || o.bool("git.disable_git")
        || d.caret().selected() != 0
        || editor.assist().ghost().isPresent()
        || !BlameRules.rested(s.git(), d, o.integer("git.inline_blame.delay_ms"))) {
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
    int start = text.lineStart(line);
    var now =
        o.text("git.inline_blame.date_style").equals("relative") ? at : Optional.<Instant>empty();
    int spaces =
        BlameRules.gap(
            end - start,
            o.integer("git.inline_blame.padding"),
            o.integer("git.inline_blame.min_column"));
    return editor.ghost(
        Optional.of(
            new Ghost(
                end,
                " ".repeat(spaces)
                    + BlameRules.label(
                        commit.get(),
                        ZoneId.systemDefault(),
                        o.bool("git.inline_blame.show_commit_summary"),
                        now),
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

  /** How strong the red and green veils behind an open change's lines are. */
  static final double VEIL = 0.16;

  /**
   * {@code editor} showing {@code d}'s open changes: their removed lines above them on a red veil,
   * their own lines on a green one, and on their first row a small bar of buttons (Stage and
   * Restore with {@code git.show_stage_restore_buttons} on, the change before or after, close)
   * shown while the pointer is on the change or the caret in it; a press on a gutter bar opens or
   * closes its change, and Escape closes the one at the caret.
   */
  public static Node.Editor<Message> hunks(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Theme t) {
    if (d.untitled()) {
      return editor;
    }
    var file = d.file();
    var g = s.git();
    var marks = GitRules.marks(g, d);
    if (marks.isEmpty()) {
      return editor;
    }
    editor =
        editor.onGutterMark(m ->
            marks.stream()
                .filter(k -> k.from() == m.from() && k.to() == m.to())
                .findFirst()
                .<Message>map(k -> new HunkMessage.Toggle(file, k.baseFrom()))
                .orElse(new MenuMessage.Close()));
    var keys = g.open(file);
    if (keys.isEmpty()) {
      return editor;
    }
    var based =
        g.files().get(file) instanceof Base.Based b
            ? Optional.of(b.base())
            : Optional.<Rope>empty();
    var removedLook = Style.empty().background(t.destructive().withAlpha(VEIL));
    var buttons =
        Style.empty()
            .background(t.card())
            .border(Border.of(1, t.border()))
            .color(t.cardForeground())
            .fontFamily(t.fonts().sans())
            .fontSize(Type.XS.size() * t.textScale())
            .hover(Style.empty().background(Kit.<Message>of(t).hover()));
    int line = Math.max(0, d.caret().line() - 1);
    boolean stageRestore = s.inUse().options().bool("git.show_stage_restore_buttons");
    var blocks = new ArrayList<InlineBlock<Message>>();
    var tints = new ArrayList<LineTint>();
    for (var mark : marks) {
      if (!keys.contains(mark.baseFrom())) {
        continue;
      }
      var actions = new ArrayList<InlineBlock.Action<Message>>();
      if (stageRestore) {
        actions.add(InlineBlock.Action.of("Stage", new HunkMessage.Stage(file, mark.baseFrom())));
      }
      if (stageRestore && based.isPresent()) {
        actions.add(
            InlineBlock.Action.of("Restore", new HunkMessage.Restore(file, mark.baseFrom())));
      }
      if (marks.size() > 1) {
        actions.add(
            InlineBlock.Action.icon(
                Icons.ARROW_UP,
                "Previous change",
                new HunkMessage.Step(file, mark.baseFrom(), false)));
        actions.add(
            InlineBlock.Action.icon(
                Icons.ARROW_DOWN,
                "Next change",
                new HunkMessage.Step(file, mark.baseFrom(), true)));
      }
      actions.add(
          InlineBlock.Action.icon(Icons.X, "Close", new HunkMessage.Toggle(file, mark.baseFrom())));
      var removed = based.map(b -> Hunks.removed(b, mark)).orElse(List.of());
      boolean caretIn = Hunks.at(marks, line).filter(mark::equals).isPresent();
      blocks.add(
          InlineBlock.<Message>of(mark.from(), removed, removedLook)
              .actions(actions, buttons)
              .onHover(mark.to() - mark.from(), caretIn));
      if (mark.to() > mark.from()) {
        tints.add(new LineTint(mark.from(), mark.to(), t.success().withAlpha(VEIL)));
      }
    }
    editor = editor.blocks(blocks).lineTints(tints);
    var here = Hunks.at(marks, line).filter(k -> keys.contains(k.baseFrom()));
    if (here.isPresent() && !editor.assist().captures().containsKey("escape")) {
      var keysNow = new HashMap<>(editor.assist().captures());
      keysNow.put("escape", new HunkMessage.Toggle(file, here.get().baseFrom()));
      editor = editor.captures(keysNow);
    }
    return editor;
  }
}
