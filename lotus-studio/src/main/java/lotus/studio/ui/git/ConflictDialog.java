package lotus.studio.ui.git;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lotus.agent.Diff;
import lotus.agent.FileChange;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Highlighter;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.ChangeCounts;
import lotus.studio.domain.git.ConflictView;
import lotus.studio.domain.git.Ribbons;
import lotus.studio.domain.merges.MergesMessage;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.ui.editor.EditorLook;

/**
 * A merge conflict's two sides compared in a dialog over the window (ADR 0117): the file and how
 * many lines the incoming change adds and removes, a row naming the current change against the
 * incoming one, then the line diff from one to the other in the editor's syntax colours, or a word
 * that both sides are the same. Read only; Escape, the scrim or the close button closes it. Pure
 * view.
 */
public final class ConflictDialog {

  private ConflictDialog() {}

  /** At most this many diff lines are drawn. */
  static final int MAX_LINES = 4000;

  /** The comparison last drawn, in which theme and colours, and what it drew. */
  private record Drawn(
      ConflictView view, Theme theme, SyntaxTheme syntax, Style code, Node<Message> node) {}

  private static volatile Drawn last;

  /** The dialog for {@code s}, while a comparison is open; the same one draws the same node. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    return s.git()
        .conflict()
        .map(v -> {
          var syntax = s.syntax();
          var code = EditorLook.font(s.inUse(), k.theme());
          var drawn = last;
          if (drawn != null
              && drawn.view() == v
              && drawn.theme() == k.theme()
              && drawn.syntax() == syntax
              && drawn.code().equals(code)) {
            return drawn.node();
          }
          var node = dialog(v, syntax, code, k);
          last = new Drawn(v, k.theme(), syntax, code, node);
          return node;
        });
  }

  private static Node<Message> dialog(
      ConflictView v, SyntaxTheme syntax, Style code, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var change = v.change();
    var path = change.path();
    var n = ChangeCounts.of(change);
    Node<Message> badge =
        ui.row(
                k.text("+" + n.added(), Type.SM).color(t.success()),
                k.text("−" + n.removed(), Type.SM).color(t.destructive()))
            .gap(t.space(1.5f));
    var summary =
        ui.row(
                k.text("Current", Type.XS).color(t.success()),
                k.text(v.ours(), Type.XS)
                    .fontFamily(code.fontFamily().orElse(t.fonts().mono()))
                    .color(t.mutedForeground()),
                k.text("against", Type.XS).color(t.mutedForeground()),
                k.text("Incoming", Type.XS).color(t.info()),
                k.text(v.theirs(), Type.XS)
                    .fontFamily(code.fontFamily().orElse(t.fonts().mono()))
                    .color(t.mutedForeground())
                    .maxLines(1)
                    .grow(1))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(8))
            .padding(Insets.symmetric(0, t.space(4)));
    Node<Message> body =
        ui.column(
                summary,
                k.separator(),
                change.before().equals(change.after())
                    ? k.muted("Both sides are the same.")
                    : diffView(change, syntax, code, k)
                        .grow(1)
                        .scrollY()
                        .key("dialog-conflict-" + change.path()))
            .grow(1);
    Message close = new MergesMessage.CloseCompare();
    var name = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
    var header =
        ui.row(
                k.icon(fileIcon(name), 16).color(t.foreground()),
                k.text(path, Type.SM)
                    .fontWeight(FontWeight.MEDIUM)
                    .color(t.foreground())
                    .maxLines(1)
                    .grow(1),
                badge,
                ui.row(),
                k.iconButton(Icons.X, close, Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .height(t.space(12))
            .padding(Insets.symmetric(0, t.space(4)));
    var panel =
        ui.column(header, k.separator(), body)
            .width(1180)
            .height(820)
            .radius(t.radiusLg())
            .border(1, t.border())
            .background(t.background())
            .shadow(k.shadowLg())
            .clip()
            .onKey("escape", close);
    var scrim = ui.row().background(Color.rgba(0, 0, 0, t.darkMode() ? 150 : 90)).onPress(close);
    return k.modal(scrim, panel);
  }

  /** The line icon of a file by its name. */
  private static Icon fileIcon(String name) {
    var lower = name.toLowerCase(Locale.ROOT);
    if (lower.matches(".*\\.(png|jpe?g|gif|svg|webp|ico|icns|bmp)$")) {
      return Icons.FILE_IMAGE;
    }
    return switch (Languages.of(name).lexer()) {
      case "json" -> Icons.FILE_BRACES;
      case "md", "xml" -> Icons.FILE_TEXT;
      case "none" ->
          lower.endsWith(".txt") || lower.endsWith(".log") ? Icons.FILE_TEXT : Icons.FILE;
      default -> Icons.FILE_CODE;
    };
  }

  /** The hunks of {@code change}: each {@code @@} line, then its lines in syntax colours. */
  private static Node.Box<Message> diffView(
      FileChange change, SyntaxTheme syntax, Style code, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var lexer = Languages.highlighter(Languages.of(change.path()), syntax);
    var out = new ArrayList<Node.Keyed<Message>>();
    int remaining = MAX_LINES;
    int index = 0;
    for (var hunk : change.hunks()) {
      var title =
          k.text("@@ −" + hunk.oldStart() + " +" + hunk.newStart() + " @@", Type.XS)
              .fontFamily(code.fontFamily().orElse(t.fonts().mono()))
              .color(t.info());
      out.add(
          ui.row(title, ui.spacer(), ui.row())
              .align(Align.CENTER)
              .padding(Insets.symmetric(t.space(1), t.space(3)))
              .background(t.info().withAlpha(0.10))
              .key("h" + index++));
      var lines = hunk.lines();
      var rendered =
          rows(lines.subList(0, Math.min(lines.size(), remaining)), lexer, syntax, code, k);
      for (var row : rendered) {
        out.add(row.key("l" + index++));
      }
      remaining -= rendered.size();
      if (rendered.size() < lines.size()) {
        out.add(k.muted("… more lines").key("more"));
        break;
      }
    }
    return ui.column(out).background(syntax.background().orElse(t.muted()));
  }

  /**
   * At most {@code max} lines of a diff of {@code fileName}'s text, in syntax colours, with the old
   * and new line numbers and a line saying how many more there are.
   */
  public static Node.Box<Message> preview(
      String fileName,
      List<Diff.Line> lines,
      SyntaxTheme syntax,
      Style code,
      int max,
      Kit<Message> k) {
    var lexer = Languages.highlighter(Languages.of(fileName), syntax);
    var out = new ArrayList<Node.Keyed<Message>>();
    var rendered = rows(lines.subList(0, Math.min(lines.size(), max)), lexer, syntax, code, k);
    int i = 0;
    for (var row : rendered) {
      out.add(row.key(i++));
    }
    if (rendered.size() < lines.size()) {
      out.add(k.muted("… " + (lines.size() - rendered.size()) + " more lines").key("more"));
    }
    return k.ui()
        .column(out)
        .background(syntax.background().orElse(k.theme().muted()))
        .radius(k.theme().radiusMd())
        .border(1, k.theme().border())
        .clip();
  }

  /**
   * The rows of {@code lines}, a diff of {@code fileName}'s text, in syntax colours and the code
   * font {@code code}, with the old and new line numbers: as the editor draws the same text.
   */
  public static List<Node.Box<Message>> lines(
      String fileName, List<Diff.Line> lines, SyntaxTheme syntax, Style code, Kit<Message> k) {
    return rows(lines, Languages.highlighter(Languages.of(fileName), syntax), syntax, code, k);
  }

  /** Diff rows in syntax colours, the lexer's state kept apart on the old and new sides. */
  private static List<Node.Box<Message>> rows(
      List<Diff.Line> lines, Highlighter lexer, SyntaxTheme syntax, Style code, Kit<Message> k) {
    var contents = contents(lines, lexer, syntax, code, k);
    var rows = new ArrayList<Node.Box<Message>>(lines.size());
    for (int i = 0; i < lines.size(); i++) {
      rows.add(diffLine(lines.get(i), contents.get(i), code, k));
    }
    return List.copyOf(rows);
  }

  /**
   * Each of {@code lines}' text in syntax colours, the lexer's state kept apart on the old and new
   * sides; one node per line, in order.
   */
  private static List<Node<Message>> contents(
      List<Diff.Line> lines, Highlighter lexer, SyntaxTheme syntax, Style code, Kit<Message> k) {
    int before = Highlighter.START;
    int after = Highlighter.START;
    var out = new ArrayList<Node<Message>>(lines.size());
    var ink = syntax.foreground().orElse(k.theme().foreground());
    for (var line : lines) {
      var source = line.text().replace("\t", "    ");
      var tokens = lexer.line(source, line.kind() == Diff.Kind.REMOVED ? before : after);
      if (line.kind() == Diff.Kind.SAME) {
        before = before == after ? tokens.end() : lexer.line(source, before).end();
      } else if (line.kind() == Diff.Kind.REMOVED) {
        before = tokens.end();
      }
      if (line.kind() != Diff.Kind.REMOVED) {
        after = tokens.end();
      }
      out.add(code(source, tokens.tokens(), ink, code, k));
    }
    return out;
  }

  /** The width of the gutter between a split diff's sides, where the bands run. */
  public static final float GUTTER = 56;

  /** How tall a split diff's row is in {@code code}: its font size by its line height. */
  public static float rowHeight(Style code) {
    return (float) Math.ceil(code.fontSize().orElse(13) * code.lineHeight().orElse(1.45));
  }

  /**
   * One hunk's {@code lines} side by side in syntax colours: the old file's lines in a column of
   * their own on the left, the new file's on the right, each run of changes joined across the
   * gutter by a curved band ({@link Ribbons}), a thin line where a side has none of a run's lines.
   * {@code press} says what a press on line {@code j} of {@code lines} sends, or null for nothing.
   */
  public static Node.Box<Message> sides(
      String fileName,
      List<Diff.Line> lines,
      SyntaxTheme syntax,
      Style code,
      java.util.function.IntFunction<Message> press,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    float row = rowHeight(code);
    var contents =
        contents(lines, Languages.highlighter(Languages.of(fileName), syntax), syntax, code, k);
    var left = new ArrayList<Node.Keyed<Message>>();
    var right = new ArrayList<Node.Keyed<Message>>();
    for (int j = 0; j < lines.size(); j++) {
      var l = lines.get(j);
      var message = press == null ? null : press.apply(j);
      if (l.kind() != Diff.Kind.ADDED) {
        left.add(half(l, true, contents.get(j), row, message, code, k).key("o" + j));
      }
      if (l.kind() != Diff.Kind.REMOVED) {
        right.add(half(l, false, contents.get(j), row, message, code, k).key("n" + j));
      }
    }
    var blocks = Ribbons.blocks(lines);
    var inks = new Ribbons.Inks(t.destructive(), t.success(), t.mutedForeground());
    Node<Message> gutter =
        ui.drawing(Ribbons.drawing(blocks, GUTTER, row, Ribbons.rows(lines), inks));
    return ui.row(
            gapped(left, Ribbons.gaps(blocks, true, inks), row, k).width(0).grow(1).clip(),
            ui.column(gutter).width(GUTTER),
            gapped(right, Ribbons.gaps(blocks, false, inks), row, k).width(0).grow(1).clip())
        .align(Align.START);
  }

  /**
   * A side's rows with a line across them at each gap, where the other side's lines go in; the
   * lines take no room and no pointer.
   */
  private static Node.Box<Message> gapped(
      List<Node.Keyed<Message>> rows, List<Ribbons.Gap> gaps, float row, Kit<Message> k) {
    var ui = k.ui();
    var column = ui.column(rows);
    if (gaps.isEmpty()) {
      return column;
    }
    var marks = new ArrayList<Node.Keyed<Message>>();
    float at = 0;
    for (var gap : gaps) {
      float y = Math.max(at, gap.row() * row - 0.5f);
      marks.add(ui.row().height(y - at).key("space-" + marks.size()));
      marks.add(ui.row().height(1).background(gap.ink()).key("gap-" + gap.row()));
      at = y + 1;
    }
    return ui.stack(column, ui.column(marks).passThrough(true));
  }

  /** A line on one side of a split diff: its number there, its sign, its text, its tint. */
  private static Node.Box<Message> half(
      Diff.Line l,
      boolean old,
      Node<Message> content,
      float row,
      Message press,
      Style code,
      Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var tint =
        switch (l.kind()) {
          case ADDED -> t.success().withAlpha(0.13);
          case REMOVED -> t.destructive().withAlpha(0.13);
          case SAME -> Color.TRANSPARENT;
        };
    var ink =
        switch (l.kind()) {
          case ADDED -> t.success();
          case REMOVED -> t.destructive();
          case SAME -> t.mutedForeground();
        };
    var sign =
        switch (l.kind()) {
          case ADDED -> "+";
          case REMOVED -> "−";
          case SAME -> " ";
        };
    var half =
        ui.row(
                number(old ? l.oldLine() : l.newLine(), code, k),
                k.text(sign, Type.XS).style(code).color(ink).width(14),
                ui.row(content).grow(1).clip())
            .gap(t.space(1))
            .align(Align.CENTER)
            .padding(Insets.symmetric(0, t.space(2)))
            .height(row)
            .background(tint);
    return press == null ? half : half.onPress(press);
  }

  private static Node<Message> code(
      String source, List<Highlighter.Token> tokens, Color ink, Style code, Kit<Message> k) {
    if (tokens.isEmpty()) {
      return k.text(source.isEmpty() ? " " : source, Type.XS)
          .style(code)
          .color(ink)
          .maxLines(1)
          .grow(1);
    }
    var parts = new ArrayList<Node.Keyed<Message>>();
    int from = 0;
    for (var token : tokens) {
      if (from < token.start()) {
        parts.add(
            run(source.substring(from, token.start()), ink, Style.empty(), code, k).key(from));
      }
      parts.add(
          run(source.substring(token.start(), token.end()), ink, token.style(), code, k)
              .key(token.start()));
      from = token.end();
    }
    if (from < source.length()) {
      parts.add(run(source.substring(from), ink, Style.empty(), code, k).key(from));
    }
    return k.ui().row(parts).width(0).grow(1).clip();
  }

  private static Node.Text<Message> run(
      String source, Color ink, Style style, Style code, Kit<Message> k) {
    return k.text(source, Type.XS).style(code).color(ink).style(style).noWrap();
  }

  /** A diff row: the old and new line numbers, the sign, then the code, on its tint. */
  private static Node.Box<Message> diffLine(
      Diff.Line line, Node<Message> content, Style code, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var tint =
        switch (line.kind()) {
          case ADDED -> t.success().withAlpha(0.13);
          case REMOVED -> t.destructive().withAlpha(0.13);
          case SAME -> Color.TRANSPARENT;
        };
    var sign =
        switch (line.kind()) {
          case ADDED -> "+";
          case REMOVED -> "−";
          case SAME -> " ";
        };
    var ink =
        switch (line.kind()) {
          case ADDED -> t.success();
          case REMOVED -> t.destructive();
          case SAME -> t.mutedForeground();
        };
    var numbers =
        ui.row(number(line.oldLine(), code, k), number(line.newLine(), code, k)).gap(t.space(1));
    var signed = k.text(sign, Type.XS).style(code).color(ink).width(14);
    return ui.row(numbers, signed, content)
        .gap(t.space(1))
        .align(Align.CENTER)
        .padding(Insets.symmetric(0, t.space(3)))
        .background(tint);
  }

  private static Node.Text<Message> number(int line, Style code, Kit<Message> k) {
    var t = k.theme();
    return k.text(line > 0 ? String.valueOf(line) : "", Type.XS)
        .style(code)
        .color(t.mutedForeground().withAlpha(0.7))
        .width(40);
  }
}
