package lotus.studio.ui.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lotus.api.Color;
import lotus.api.Delta;
import lotus.api.Inlay;
import lotus.api.Node;
import lotus.api.Paints;
import lotus.api.Style;
import lotus.kit.SyntaxTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.settings.Options;

/**
 * What a language server adds to a file's lines, on its editor (ADR 0139): its inlay hints of the
 * kinds the settings show, in the code's ink faded on a faint pill, and the names it classed
 * painted in the syntax theme's colour for their scope over the highlighter's colours. Only answers
 * for the shown text are drawn. Pure view, but for the results it remembers ({@link #drawn}), so
 * the same entry and look give the editor the same instances every frame.
 */
public final class DecorView {

  private DecorView() {}

  /**
   * What an entry is drawn as, for one look.
   *
   * @param inlays the hints shown
   * @param paints the names painted
   */
  public record Drawn(List<Inlay> inlays, Paints paints) {
    /** Nothing drawn. */
    public static final Drawn NONE = new Drawn(List.of(), Paints.NONE);
  }

  private record Memo(
      Decorations.Entry entry,
      SyntaxTheme syntax,
      Color ink,
      String root,
      Decorations.Flags flags,
      Drawn drawn) {}

  private static final int KEPT = 16;

  private static volatile Map<Path, Memo> last = Map.of();

  private record Read(Options options, Decorations.Flags flags) {}

  private static volatile Read read;

  /**
   * {@code editor} of {@code d} with the inlay hints and paints of its server's answers for its
   * text, in {@code syntax} with hints in {@code ink}, as {@code options} switch them; the editor
   * unchanged with both switches off. While the answers, the options and the look stay, it
   * allocates nothing and hands the editor the same instances.
   */
  public static Node.Editor<Message> decorate(
      Node.Editor<Message> editor,
      Studio s,
      Tab.Doc d,
      Options options,
      SyntaxTheme syntax,
      Color ink) {
    var flags = flags(options);
    if (!flags.asks()) {
      return editor;
    }
    var e = s.lsp().decorations().docs().get(d.file());
    if (e == null || (e.text() != d.text() && !e.text().equals(d.text()))) {
      return editor;
    }
    var drawn = drawn(d.file(), e, syntax, ink, d.language().scope(), flags);
    return drawn == Drawn.NONE ? editor : editor.inlays(drawn.inlays()).paints(drawn.paints());
  }

  private static Decorations.Flags flags(Options o) {
    var r = read;
    if (r != null && (r.options() == o || r.options().equals(o))) {
      return r.flags();
    }
    var f = Decorations.Flags.of(o);
    read = new Read(o, f);
    return f;
  }

  /**
   * What {@code e} is drawn as under {@code syntax}, hints in {@code ink}: the inlays of the hint
   * kinds {@code flags} show and the paints of the scopes the theme colours. The last one is kept,
   * per file (at most 16 files), so the same entry and look give the same instances in every pane.
   * Law ({@code DecorViewLawsTest}): with both switches off nothing is drawn.
   */
  public static Drawn drawn(
      Path file,
      Decorations.Entry e,
      SyntaxTheme syntax,
      Color ink,
      String root,
      Decorations.Flags flags) {
    var kept = last;
    var memo = kept.get(file);
    boolean sameLook =
        memo != null
            && memo.flags().equals(flags)
            && memo.root().equals(root)
            && memo.ink().equals(ink)
            && (memo.syntax() == syntax || memo.syntax().equals(syntax));
    if (sameLook && memo.entry() == e) {
      return memo.drawn();
    }
    var carried = sameLook ? carried(memo.entry(), memo.drawn(), e) : null;
    var drawn = carried != null ? carried : fresh(e, syntax, ink, root, flags);
    var next = new HashMap<Path, Memo>(kept.size() < KEPT ? kept : Map.of());
    next.put(file, new Memo(e, syntax, ink, root, flags, drawn));
    last = Map.copyOf(next);
    return drawn;
  }

  /** What {@code e} is drawn as, made anew from its hints and marks. */
  static Drawn fresh(
      Decorations.Entry e, SyntaxTheme syntax, Color ink, String root, Decorations.Flags flags) {
    var inlays = inlays(e, ink, flags);
    var paints = paints(e, syntax, root, flags);
    return inlays.isEmpty() && paints == Paints.NONE ? Drawn.NONE : new Drawn(inlays, paints);
  }

  /**
   * {@code was}, the drawing of {@code before}, carried to {@code e} when {@code e} holds exactly
   * {@code before}'s hints and marks carried through the edit between their texts ({@link
   * Decorations.Entry#moved}): the inlays before the edit kept as they are, those after it moved,
   * the paints moved as arrays. Null when {@code e} is anything else, so it is drawn anew. Law
   * ({@code DecorViewLawsTest}): what it gives equals {@link #fresh} of {@code e}.
   */
  static Drawn carried(Decorations.Entry before, Drawn was, Decorations.Entry e) {
    if (e.hints() == before.hints() && e.marks() == before.marks()) {
      return was;
    }
    if (e.fresh() || e.text() == before.text()) {
      return null;
    }
    var delta = Delta.diff(before.text(), e.text());
    if (delta.isIdentity()) {
      return null;
    }
    var r = delta.replacements().getFirst();
    int from = r.from();
    int to = r.to();
    int shift = r.text().length() - (to - from);
    if (!hintsMoved(before.hints(), e.hints(), from, to, shift)
        || !marksMoved(before.marks(), e.marks(), from, to, shift)) {
      return null;
    }
    var inlays = movedInlays(was.inlays(), from, to, shift);
    var paints = was.paints().moved(from, to, shift);
    return inlays.isEmpty() && paints.isEmpty() ? Drawn.NONE : new Drawn(inlays, paints);
  }

  private static boolean hintsMoved(
      List<Decorations.Placed> was, List<Decorations.Placed> now, int from, int to, int shift) {
    int j = 0;
    for (var h : was) {
      int at = h.at() < from ? h.at() : h.at() > to ? h.at() + shift : -1;
      if (at < 0) {
        continue;
      }
      if (j >= now.size() || now.get(j).at() != at || now.get(j).hint() != h.hint()) {
        return false;
      }
      j++;
    }
    return j == now.size();
  }

  private static boolean marksMoved(
      List<Decorations.Mark> was, List<Decorations.Mark> now, int from, int to, int shift) {
    int j = 0;
    for (var k : was) {
      int by = k.end() < from ? 0 : k.start() > to ? shift : Integer.MIN_VALUE;
      if (by == Integer.MIN_VALUE) {
        continue;
      }
      if (j >= now.size()) {
        return false;
      }
      var m = now.get(j);
      if (m.start() != k.start() + by || m.end() != k.end() + by || !m.scope().equals(k.scope())) {
        return false;
      }
      j++;
    }
    return j == now.size();
  }

  private static List<Inlay> movedInlays(List<Inlay> was, int from, int to, int shift) {
    if (was.isEmpty()) {
      return was;
    }
    var out = new ArrayList<Inlay>(was.size());
    for (var i : was) {
      if (i.at() < from) {
        out.add(i);
      } else if (i.at() > to) {
        out.add(new Inlay(i.at() + shift, i.text(), i.look(), i.left(), i.right()));
      }
    }
    return out.isEmpty() ? List.of() : List.copyOf(out);
  }

  private static List<Inlay> inlays(Decorations.Entry e, Color ink, Decorations.Flags flags) {
    if (!flags.hints() || e.hints().isEmpty()) {
      return List.of();
    }
    var look = Style.empty().color(ink.withAlpha(0.6)).background(ink.withAlpha(0.07));
    var out = new ArrayList<Inlay>(e.hints().size());
    for (var h : e.hints()) {
      var hint = h.hint();
      if (flags.shows(hint.kind()) && !hint.label().isBlank()) {
        out.add(new Inlay(h.at(), hint.label().strip(), look, hint.padLeft(), hint.padRight()));
      }
    }
    return out.isEmpty() ? List.of() : List.copyOf(out);
  }

  /**
   * The style of each scope in one syntax theme under one root scope, kept while they stay: a
   * theme's answer for a scope never changes, and scoring a scope reads every rule.
   */
  private record Styles(SyntaxTheme syntax, String root, Map<String, Style> byScope) {}

  private static volatile Styles styles;

  private static Map<String, Style> styles(SyntaxTheme syntax, String root) {
    var s = styles;
    if (s != null && s.syntax() == syntax && s.root().equals(root)) {
      return s.byScope();
    }
    var next = new Styles(syntax, root, new ConcurrentHashMap<>());
    styles = next;
    return next.byScope();
  }

  private static Paints paints(
      Decorations.Entry e, SyntaxTheme syntax, String root, Decorations.Flags flags) {
    if (!flags.tokens() || e.marks().isEmpty()) {
      return Paints.NONE;
    }
    var styles = styles(syntax, root);
    var out = new ArrayList<Paints.Paint>(e.marks().size());
    for (var k : e.marks()) {
      var style = styles.computeIfAbsent(k.scope(), sc -> syntax.style(root, sc));
      if (!style.equals(Style.empty())) {
        out.add(new Paints.Paint(k.start(), k.end(), style));
      }
    }
    return out.isEmpty() ? Paints.NONE : Paints.of(out);
  }
}
