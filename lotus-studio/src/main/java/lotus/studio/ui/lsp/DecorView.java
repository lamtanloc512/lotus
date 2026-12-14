package lotus.studio.ui.lsp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Color;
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
    if (memo != null
        && memo.entry() == e
        && memo.flags().equals(flags)
        && memo.root().equals(root)
        && memo.ink().equals(ink)
        && (memo.syntax() == syntax || memo.syntax().equals(syntax))) {
      return memo.drawn();
    }
    var inlays = inlays(e, ink, flags);
    var paints = paints(e, syntax, root, flags);
    var drawn = inlays.isEmpty() && paints == Paints.NONE ? Drawn.NONE : new Drawn(inlays, paints);
    var next = new HashMap<Path, Memo>(kept.size() < KEPT ? kept : Map.of());
    next.put(file, new Memo(e, syntax, ink, root, flags, drawn));
    last = Map.copyOf(next);
    return drawn;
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

  private static Paints paints(
      Decorations.Entry e, SyntaxTheme syntax, String root, Decorations.Flags flags) {
    if (!flags.tokens() || e.marks().isEmpty()) {
      return Paints.NONE;
    }
    var styles = new HashMap<String, Style>();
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
