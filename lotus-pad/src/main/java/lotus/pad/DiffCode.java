package lotus.pad;

import java.util.ArrayList;
import java.util.List;
import lotus.agent.Diff;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.Highlighter;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.kit.Type;
import lotus.pad.agent.Excerpt;
import lotus.pad.syntax.Languages;

/**
 * The editor's syntax colours for diff rows, with separate lexer state on the old and new sides of
 * each hunk, and for the numbered lines of a file a tool read, in the given code font layered over
 * the theme's small monospace style. A {@code row} above zero draws every diff row exactly that
 * many pixels tall, with no padding above or below.
 */
record DiffCode(SyntaxTheme syntax, Highlighter lexer, Style font, float row) {

  /** Which line numbers and syntax state to draw for a diff row. */
  enum Layout {
    UNIFIED,
    BEFORE,
    AFTER
  }

  static DiffCode of(String path, SyntaxTheme syntax) {
    return of(path, syntax, Style.empty());
  }

  /** At the code size {@code size}, as editors draw code. */
  static DiffCode of(String path, SyntaxTheme syntax, float size) {
    return of(
        path, syntax, size > 0 ? Style.empty().fontSize(size).lineHeight(1.5f) : Style.empty());
  }

  static DiffCode of(String path, SyntaxTheme syntax, Style font) {
    return new DiffCode(syntax, Languages.highlighter(Languages.of(path), syntax), font, 0);
  }

  /**
   * Dense rows for a review at the code size {@code size} (12 when unset): {@link #rowHeight}
   * pixels each.
   */
  static DiffCode dense(String path, SyntaxTheme syntax, float size) {
    float at = size > 0 ? size : 12;
    return new DiffCode(
        syntax,
        Languages.highlighter(Languages.of(path), syntax),
        Style.empty().fontSize(at).lineHeight(1.3f),
        rowHeight(at));
  }

  /** The height of a dense row at the code size {@code size}. */
  static float rowHeight(float size) {
    return Math.round(size * 1.42f);
  }

  Color page(Kit<Pad.Msg> k) {
    return syntax.background().orElse(k.theme().muted());
  }

  List<Node.Box<Pad.Msg>> rows(List<Diff.Line> lines, int limit, Kit<Pad.Msg> k) {
    return rows(lines.subList(0, Math.min(lines.size(), limit)), Layout.UNIFIED, k);
  }

  /** Draw a hunk or one projection of it, in source order. */
  List<Node.Box<Pad.Msg>> rows(List<Diff.Line> lines, Layout layout, Kit<Pad.Msg> k) {
    int before = Highlighter.START;
    int after = Highlighter.START;
    var rows = new ArrayList<Node.Box<Pad.Msg>>();
    var ink = syntax.foreground().orElse(k.theme().foreground());
    for (var line : lines) {
      if (layout == Layout.BEFORE && line.kind() == Diff.Kind.ADDED
          || layout == Layout.AFTER && line.kind() == Diff.Kind.REMOVED) {
        continue;
      }
      var source = line.text().replace("\t", "    ");
      var tokens =
          lexer.line(
              source, layout == Layout.BEFORE || line.kind() == Diff.Kind.REMOVED ? before : after);
      if (line.kind() == Diff.Kind.SAME && layout != Layout.AFTER) {
        before =
            layout == Layout.BEFORE || before == after
                ? tokens.end()
                : lexer.line(source, before).end();
      } else if (line.kind() == Diff.Kind.REMOVED) {
        before = tokens.end();
      }
      if (line.kind() != Diff.Kind.REMOVED && layout != Layout.BEFORE) {
        after = tokens.end();
      }
      var drawn =
          HarnessView.diffLine(line, code(source, tokens.tokens(), ink, k), layout, font, k);
      rows.add(
          row > 0 ? drawn.height(row).padding(Insets.symmetric(0, k.theme().space(3))) : drawn);
    }
    return List.copyOf(rows);
  }

  /**
   * The lines of a file as read: each line's number, then its code, the lexer's state carried down.
   */
  List<Node.Box<Pad.Msg>> rows(List<Excerpt.Line> lines, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var ink = syntax.foreground().orElse(t.foreground());
    float size = (float) font.fontSize().orElse(0);
    float wide = size > 0 ? size * 3.4f : 40;
    int state = Highlighter.START;
    var rows = new ArrayList<Node.Box<Pad.Msg>>();
    for (var line : lines) {
      var source = line.text().replace("\t", "    ");
      var tokens = lexer.line(source, state);
      state = tokens.end();
      var number =
          k.text(String.valueOf(line.number()), Type.XS)
              .fontFamily(t.fonts().mono())
              .style(font)
              .color(t.mutedForeground().withAlpha(0.7))
              .noWrap();
      rows.add(
          ui.row(ui.row(ui.spacer(), number).width(wide), code(source, tokens.tokens(), ink, k))
              .gap(t.space(3))
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(0.5f), t.space(3))));
    }
    return List.copyOf(rows);
  }

  private Node<Pad.Msg> code(
      String source, List<Highlighter.Token> tokens, Color ink, Kit<Pad.Msg> k) {
    if (tokens.isEmpty()) {
      return k.text(source, Type.XS)
          .fontFamily(k.theme().fonts().mono())
          .style(font)
          .color(ink)
          .maxLines(1)
          .grow(1);
    }
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    int from = 0;
    for (var token : tokens) {
      if (from < token.start()) {
        parts.add(run(source.substring(from, token.start()), ink, Style.empty(), k).key(from));
      }
      parts.add(
          run(source.substring(token.start(), token.end()), ink, token.style(), k)
              .key(token.start()));
      from = token.end();
    }
    if (from < source.length()) {
      parts.add(run(source.substring(from), ink, Style.empty(), k).key(from));
    }
    return k.ui().row(parts).width(0).grow(1).clip();
  }

  private Node.Text<Pad.Msg> run(String source, Color ink, Style style, Kit<Pad.Msg> k) {
    return k.text(source, Type.XS)
        .fontFamily(k.theme().fonts().mono())
        .style(font)
        .color(ink)
        .style(style)
        .noWrap();
  }
}
