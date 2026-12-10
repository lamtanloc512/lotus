package lotus.studio.domain.git;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lotus.api.Rope;
import lotus.git.Gutter;
import lotus.git.Patch;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.search.FindRules;

/**
 * Changes shown where they are, as pure rules: a change's base lines put back in the text, the
 * patch that stages it alone, the change at the caret, the changes kept open as the marks move, and
 * the next or previous change from the caret.
 *
 * <p>Laws ({@code HunksLawsTest}): restoring every change, last first, gives the base; the patch
 * that stages a change, applied to the base, gives the base with that change alone; an open change
 * stays open while a mark stands for it and is dropped when none does.
 */
public final class Hunks {

  private Hunks() {}

  /**
   * {@code text}'s lines with their breaks: a final break makes no empty line, as the marks count
   * lines.
   */
  public static List<String> chunks(CharSequence text) {
    var out = new ArrayList<String>();
    var s = text.toString();
    int start = 0;
    while (start < s.length()) {
      int end = s.indexOf('\n', start);
      int to = end < 0 ? s.length() : end + 1;
      out.add(s.substring(start, to));
      start = to;
    }
    return out;
  }

  /**
   * A text as the marks count it: its lines without their breaks, and whether it ends in a break.
   */
  public record Lines(List<String> lines, boolean broken) {
    public static Lines of(CharSequence text) {
      var out = new ArrayList<String>();
      for (var chunk : chunks(text)) {
        out.add(chunk.endsWith("\n") ? chunk.substring(0, chunk.length() - 1) : chunk);
      }
      return new Lines(out, text.length() == 0 || text.charAt(text.length() - 1) == '\n');
    }
  }

  /**
   * {@code text} with {@code mark}'s lines replaced by the base lines it stands for. The result
   * ends in a break as the text does, unless the change reaches the text's end, when it ends as the
   * base does.
   */
  public static String restored(CharSequence text, CharSequence base, Gutter.Mark mark) {
    var t = Lines.of(text);
    var b = Lines.of(base);
    int from = Math.min(mark.from(), t.lines().size());
    int to = Math.min(mark.to(), t.lines().size());
    int baseFrom = Math.min(mark.baseFrom(), b.lines().size());
    int baseTo = Math.min(mark.baseTo(), b.lines().size());
    var out = new ArrayList<>(t.lines().subList(0, from));
    out.addAll(b.lines().subList(baseFrom, baseTo));
    out.addAll(t.lines().subList(to, t.lines().size()));
    boolean broken = to < t.lines().size() ? t.broken() : baseTo < b.lines().size() || b.broken();
    return out.isEmpty() ? "" : String.join("\n", out) + (broken ? "\n" : "");
  }

  /**
   * The base lines {@code mark} stands for, without their breaks; read from the rope, so a frame
   * reads only them.
   */
  public static List<String> removed(Rope base, Gutter.Mark mark) {
    var out = new ArrayList<String>();
    for (int i = mark.baseFrom(); i < Math.min(mark.baseTo(), base.lineCount()); i++) {
      out.add(base.slice(base.lineStart(i), base.lineEnd(i)).toString());
    }
    return out;
  }

  /**
   * The patch that stages {@code mark} alone: the base's lines it stands for removed and the
   * buffer's lines it covers added, with three lines of the base around them, as {@code git apply
   * --cached} takes it.
   */
  public static Patch stagePatch(String base, String text, Gutter.Mark mark) {
    var b = Patch.lines(base);
    var t = Patch.lines(text);
    var script = new ArrayList<Patch.Line>();
    int baseFrom = Math.min(mark.baseFrom(), b.size());
    int baseTo = Math.min(mark.baseTo(), b.size());
    var head = new ArrayList<>(b.subList(0, baseFrom));
    int from = Math.min(mark.from(), t.size());
    boolean textEnds = !text.isEmpty() && text.charAt(text.length() - 1) == '\n';
    boolean endsAtHead =
        mark.to() == mark.from() && baseTo == b.size() && from == t.size() && from > 0;
    if (endsAtHead && !head.isEmpty() && head.getLast().newline() != textEnds) {
      var last = head.removeLast();
      script.addAll(head);
      script.add(new Patch.Line(Patch.Kind.REMOVED, last.text(), last.newline()));
      for (var l : b.subList(baseFrom, baseTo)) {
        script.add(new Patch.Line(Patch.Kind.REMOVED, l.text(), l.newline()));
      }
      script.add(new Patch.Line(Patch.Kind.ADDED, t.get(from - 1).text(), textEnds));
      return Patch.of(script, 3);
    }
    if (!head.isEmpty() && !head.getLast().newline() && from > 0 && mark.to() > mark.from()) {
      var last = head.removeLast();
      script.addAll(head);
      script.add(new Patch.Line(Patch.Kind.REMOVED, last.text(), false));
      script.add(new Patch.Line(Patch.Kind.ADDED, t.get(from - 1).text(), true));
    } else {
      script.addAll(head);
    }
    for (var l : b.subList(baseFrom, baseTo)) {
      script.add(new Patch.Line(Patch.Kind.REMOVED, l.text(), l.newline()));
    }
    var added = t.subList(Math.min(mark.from(), t.size()), Math.min(mark.to(), t.size()));
    for (int i = 0; i < added.size(); i++) {
      var l = added.get(i);
      boolean last = i == added.size() - 1;
      boolean newline = l.newline() || last && baseTo < b.size();
      script.add(new Patch.Line(Patch.Kind.ADDED, l.text(), newline));
    }
    script.addAll(b.subList(baseTo, b.size()));
    return Patch.of(script, 3);
  }

  /** The mark the caret's line (from 0) is in: on its lines, or just below a removal. */
  public static Optional<Gutter.Mark> at(List<Gutter.Mark> marks, int line) {
    for (var mark : marks) {
      if (mark.from() == mark.to()
          ? line == mark.from() || line == mark.from() - 1
          : line >= mark.from() && line < mark.to()) {
        return Optional.of(mark);
      }
    }
    return Optional.empty();
  }

  /**
   * {@code open}, the changes of one file shown inline (each known by its first base line), kept
   * for its {@code marks}: each key moves to the first base line of the mark whose base lines hold
   * it (a mark that merged with an edit begins earlier), and is dropped when no mark does.
   */
  public static Set<Integer> carry(Set<Integer> open, List<Gutter.Mark> marks) {
    var kept = new TreeSet<Integer>();
    for (int key : open) {
      for (var mark : marks) {
        if (mark.baseFrom() == key || mark.baseFrom() <= key && key < mark.baseTo()) {
          kept.add(mark.baseFrom());
          break;
        }
      }
    }
    return Set.copyOf(kept);
  }

  /** The lines a change covers, as people count them. */
  public static String lines(Gutter.Mark mark) {
    int from = mark.from() + 1;
    return switch (mark.kind()) {
      case REMOVED -> "the lines removed above line " + from;
      case ADDED, MODIFIED ->
          mark.to() - mark.from() == 1 ? "line " + from : "lines " + from + "\u2013" + mark.to();
    };
  }

  /**
   * The place after {@code at} among {@code places} when {@code next}, else the one before it; the
   * first (or last) place when there is none further on, so repeating the key goes round. Empty
   * when there are no places.
   *
   * <p>Laws ({@code HunksLawsTest}): the answer is one of {@code places}; with one place the answer
   * is that place; going next then back from a place comes back to it.
   */
  public static Optional<Lsp.Pos> around(List<Lsp.Pos> places, Lsp.Pos at, boolean next) {
    if (places.isEmpty()) {
      return Optional.empty();
    }
    var sorted = places.stream().sorted().distinct().toList();
    if (next) {
      return Optional.of(
          sorted.stream().filter(p -> p.compareTo(at) > 0).findFirst().orElse(sorted.getFirst()));
    }
    return Optional.of(
        sorted.reversed().stream()
            .filter(p -> p.compareTo(at) < 0)
            .findFirst()
            .orElse(sorted.getLast()));
  }

  /** A change and the file it is in. */
  public record Here(Path file, Gutter.Mark mark) {}

  /** The text file shown, when it is saved somewhere. */
  public static Optional<Tab.Doc> shown(Studio s) {
    return FindRules.doc(s).filter(d -> !d.untitled());
  }

  /** The change at the caret of the file shown: on its lines, or just below a removal. */
  public static Optional<Here> atCaret(Studio s) {
    return shown(s)
        .flatMap(d ->
            at(GitRules.marks(s.git(), d), Math.max(0, d.caret().line() - 1))
                .map(mark -> new Here(d.file(), mark)));
  }

  /**
   * {@code msg} when the file shown has changes ({@code atCaret}: one at the caret), for the
   * command palette and the keys, which offer only what does something now.
   */
  public static Optional<Message> command(Studio s, Message msg, boolean atCaret) {
    boolean some =
        atCaret
            ? atCaret(s).isPresent()
            : shown(s).filter(d -> !GitRules.marks(s.git(), d).isEmpty()).isPresent();
    return some ? Optional.of(msg) : Optional.empty();
  }

  /**
   * The jump to the start of the next (or previous) run of changed lines of the file shown (Go to
   * Next Change), going round at the end; empty when it has none.
   */
  public static Optional<Message> change(Studio s, boolean next) {
    var doc = shown(s);
    if (doc.isEmpty()) {
      return Optional.empty();
    }
    var d = doc.get();
    int last = Math.max(0, d.text().lineCount() - 1);
    var starts =
        GitRules.marks(s.git(), d).stream()
            .map(mark -> new Lsp.Pos(Math.min(mark.from(), last), 0))
            .toList();
    var caret = new Lsp.Pos(Math.max(0, d.caret().line() - 1), Math.max(0, d.caret().column() - 1));
    return around(starts, caret, next)
        .map(p -> new LspMessage.GoTo(new Lsp.Location(d.file(), new Lsp.Span(p, p))));
  }
}
