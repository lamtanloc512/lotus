package lotus.pad;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Anchor;
import lotus.api.Cells;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Highlighter;
import lotus.api.Insets;
import lotus.api.Keystroke;
import lotus.api.Node;
import lotus.api.Platform;
import lotus.api.Style;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.MenuEntry;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.pad.lsp.Library;
import lotus.pad.lsp.Lsp;
import lotus.pad.syntax.Languages;
import lotus.pad.text.Memo;

/**
 * How {@link References} is drawn: a header with the count and the tools, then the files, each a
 * header row with the excerpts under it. Each excerpt is one {@link Node.Grid} of cells (the line
 * numbers, the code in the file's colours, the place marked), so a results tab of two thousand
 * places is a few thousand nodes that scroll, and the painter leaves out those that are off screen.
 * Pure functions of the model and the theme; {@link #cells} needs no kit.
 */
final class ReferencesView {

  private ReferencesView() {}

  /** The cells a row is padded to, so a band behind a line reaches the right edge of any window. */
  static final int BLEED = 260;

  /** The widest line shown whole; a longer one is cut around its place. */
  static final int MAX_COLUMNS = 180;

  /** A tab is four cells. */
  private static final int TAB = 4;

  /**
   * What the cells are drawn with.
   *
   * @param text code the highlighter left alone
   * @param number line numbers
   * @param line the band behind a line with a place, or none
   * @param range behind the place itself
   * @param chosen the band behind the line the keyboard is on
   * @param chosenRange behind the place the keyboard is on
   * @param dim how much of its strength the code around a place keeps
   */
  record Ink(
      Color text,
      Color number,
      Optional<Color> line,
      Color range,
      Color chosen,
      Color chosenRange,
      double dim,
      Color error,
      Color warning,
      Color info) {

    /** The colour of a problem of severity {@code s}. */
    Color of(Lsp.Severity s) {
      return switch (s) {
        case ERROR -> error;
        case WARNING -> warning;
        case INFO, HINT -> info;
      };
    }
  }

  /** The ink of {@code theme}, with code in {@code syntaxInk}. */
  static Ink ink(Theme t, Color syntaxInk) {
    return new Ink(
        syntaxInk,
        t.mutedForeground().withAlpha(0.85),
        Optional.of(t.foreground().withAlpha(0.055)),
        t.info().withAlpha(0.30),
        t.primary().withAlpha(0.18),
        t.primary().withAlpha(0.42),
        0.72,
        t.destructive(),
        t.warning(),
        t.info());
  }

  // ---- the rows of an excerpt
  // ----------------------------------------------------------------------------

  /** The most lines of one problem's message an excerpt shows. */
  static final int NOTE_LINES = 4;

  /**
   * One row of an excerpt: the note that lines were left out above, a line of the file, or a line
   * of a message.
   */
  sealed interface Row permits Gap, Line, Note {}

  /** The first row, saying lines were left out above. */
  record Gap() implements Row {}

  /** Line {@code n} of the file, from 0. */
  record Line(int n) implements Row {}

  /** Line {@code index} of the message of {@code hit}'s problem, which reads {@code text}. */
  record Note(References.Hit hit, int index, String text) implements Row {}

  /**
   * The rows of {@code chunk}: the gap row first when {@code gap}, then each line, and under a line
   * the message of every problem that starts on it, at most {@link #NOTE_LINES} lines of each.
   * Pure.
   */
  static List<Row> rows(References.Chunk chunk, boolean gap) {
    var out = new ArrayList<Row>(chunk.lines() + 1);
    if (gap) {
      out.add(new Gap());
    }
    for (int n = chunk.from(); n < chunk.to(); n++) {
      out.add(new Line(n));
      for (var h : chunk.hits()) {
        if (h.line() != n || h.problem().isEmpty()) {
          continue;
        }
        var text =
            h.problem()
                .get()
                .message()
                .strip()
                .lines()
                .map(String::stripTrailing)
                .filter(l -> !l.isBlank())
                .toList();
        var shown = text.isEmpty() ? List.of("") : text;
        for (int i = 0; i < Math.min(NOTE_LINES, shown.size()); i++) {
          var line =
              i == NOTE_LINES - 1 && shown.size() > NOTE_LINES
                  ? shown.get(i) + " \u2026"
                  : shown.get(i);
          out.add(new Note(h, i, line));
        }
      }
    }
    return out;
  }

  // ---- the cells of an excerpt
  // ---------------------------------------------------------------------------

  /**
   * The cells of {@code chunk}: for each line its number, then the code in the colours {@code h}
   * gives it, a band behind the lines that hold a place (and a stronger one behind the line of
   * {@code chosen}), the place itself marked. Lines are cut to {@link #MAX_COLUMNS} around their
   * place; tabs are four cells.
   *
   * @param lines the file's lines, or null when it could not be read
   * @param digits the width of the number column
   * @param compact one place a row: no band, the code in full strength
   * @param gap a first row that says lines were left out above: {@code ⋯} in the number column and
   *     a hairline
   */
  static Cells cells(
      References.Chunk chunk,
      List<String> lines,
      Highlighter h,
      int digits,
      Ink ink,
      Optional<References.Hit> chosen,
      boolean compact,
      boolean gap) {
    var layout = rows(chunk, gap);
    var rows = new ArrayList<Cells.Line>(layout.size());
    int state = Highlighter.START;
    for (var row : layout) {
      if (row instanceof Gap) {
        var dots = " ".repeat(Math.max(0, digits - 1)) + "\u22ef";
        rows.add(
            new Cells.Line(
                List.of(
                    new Cells.Run(0, dots, dots.length(), Cells.Look.of(ink.number())),
                    new Cells.Run(
                        digits,
                        " ".repeat(BLEED - digits),
                        BLEED - digits,
                        new Cells.Look(
                            ink.number().withAlpha(0.22),
                            Optional.empty(),
                            false,
                            false,
                            true,
                            false)))));
        continue;
      }
      if (row instanceof Note note) {
        rows.add(note(note, lines, digits, ink, chosen.filter(note.hit()::equals).isPresent()));
        continue;
      }
      int n = ((Line) row).n();
      var full = lines != null && n < lines.size() ? lines.get(n) : "";
      boolean hit = false;
      boolean pick = false;
      var marked = new boolean[full.length() + 1];
      var picked = new boolean[full.length() + 1];
      int first = -1;
      for (var p : chunk.hits()) {
        if (n < p.line() || n > p.endLine()) {
          continue;
        }
        hit = true;
        int from = n == p.line() ? p.span().start().character() : 0;
        int to = n == p.endLine() ? p.span().end().character() : full.length();
        from = Math.clamp(from, 0, full.length());
        to = Math.clamp(Math.max(to, from + 1), 0, full.length());
        if (first < 0) {
          first = from;
        }
        boolean isChosen = chosen.isPresent() && chosen.get().equals(p);
        pick |= isChosen;
        for (int i = from; i < to; i++) {
          marked[i] = true;
          picked[i] |= isChosen;
        }
      }
      var tokens =
          full.length() <= 2_000 ? h.line(full, state) : new Highlighter.Line(List.of(), state);
      state = tokens.end();
      rows.add(
          row(
              n,
              full,
              tokens.tokens(),
              marked,
              picked,
              hit,
              pick,
              Math.max(first, 0),
              digits,
              ink,
              compact));
    }
    return new Cells(BLEED, Math.max(1, rows.size()), rows, Optional.empty());
  }

  /**
   * A line of a problem's message: under the code where the problem starts, a dot in its severity's
   * colour on the first line, the text cut at {@link #MAX_COLUMNS}, on a band of that colour.
   */
  private static Cells.Line note(
      Note note, List<String> lines, int digits, Ink ink, boolean chosen) {
    var p = note.hit().problem().orElseThrow();
    var colour = ink.of(p.severity());
    var band = Optional.of(colour.withAlpha(chosen ? 0.16 : 0.08));
    int n = note.hit().line();
    var code = lines != null && n < lines.size() ? lines.get(n) : "";
    int indent = 0;
    while (indent < code.length() && (code.charAt(indent) == ' ' || code.charAt(indent) == '\t')) {
      indent += code.charAt(indent) == '\t' ? TAB : 1;
    }
    int column = digits + 2 + Math.min(indent, 40);
    var runs = new ArrayList<Cells.Run>();
    runs.add(
        new Cells.Run(
            0,
            " ".repeat(column),
            column,
            new Cells.Look(ink.number(), band, false, false, false, false)));
    var mark = note.index() == 0 ? "\u25cf " : "  ";
    runs.add(
        new Cells.Run(column, mark, 2, new Cells.Look(colour, band, false, false, false, false)));
    int room = Math.max(1, MAX_COLUMNS - 2);
    var text = note.text().replace('\t', ' ');
    text = text.length() > room ? text.substring(0, room - 1) + "\u2026" : text;
    if (!text.isEmpty()) {
      runs.add(
          new Cells.Run(
              column + 2,
              text,
              text.length(),
              new Cells.Look(ink.text(), band, false, false, false, false)));
    }
    int used = column + 2 + text.length();
    if (note.index() == 0 && !p.source().isBlank() && used + p.source().length() + 2 < BLEED) {
      var source = "  " + p.source();
      runs.add(
          new Cells.Run(
              used,
              source,
              source.length(),
              new Cells.Look(ink.number(), band, false, false, false, false)));
      used += source.length();
    }
    if (used < BLEED) {
      runs.add(
          new Cells.Run(
              used,
              " ".repeat(BLEED - used),
              BLEED - used,
              new Cells.Look(ink.text(), band, false, false, false, false)));
    }
    return new Cells.Line(runs);
  }

  private static Cells.Line row(
      int n,
      String full,
      List<Highlighter.Token> tokens,
      boolean[] marked,
      boolean[] picked,
      boolean hit,
      boolean pick,
      int firstHit,
      int digits,
      Ink ink,
      boolean compact) {
    // the line's characters, one per cell, with how each is drawn; a tab becomes four cells
    var text = new StringBuilder();
    var fg = new ArrayList<Color>();
    var bold = new ArrayList<Boolean>();
    var italic = new ArrayList<Boolean>();
    var mark = new ArrayList<Integer>(); // 0 none, 1 place, 2 the place the keyboard is on
    var tint = new Color[full.length()];
    var weight = new boolean[full.length()];
    var slant = new boolean[full.length()];
    for (var t : tokens) {
      for (int i = t.start(); i < Math.min(t.end(), full.length()); i++) {
        tint[i] = t.style().color().orElse(null);
        weight[i] =
            t.style().fontWeight().filter(w -> w.compareTo(FontWeight.SEMI_BOLD) >= 0).isPresent();
        slant[i] = t.style().italic().orElse(false);
      }
    }
    double strength = hit || compact ? 1 : ink.dim();
    int firstColumn = 0;
    for (int i = 0; i < full.length(); i++) {
      if (i == firstHit) {
        firstColumn = text.length();
      }
      char c = full.charAt(i);
      int width = c == '\t' ? TAB : 1;
      char shown = c < ' ' ? ' ' : c;
      var base = tint[i] != null ? tint[i] : ink.text();
      var color = strength >= 1 ? base : base.withAlpha(strength * base.alpha() / 255.0);
      for (int k = 0; k < width; k++) {
        text.append(shown);
        fg.add(color);
        bold.add(weight[i]);
        italic.add(slant[i]);
        mark.add(picked[i] ? 2 : marked[i] ? 1 : 0);
      }
    }
    if (firstHit >= full.length()) {
      firstColumn = text.length();
    }
    // a long line is cut around its place, with an ellipsis at each cut end
    int length = text.length();
    int start = 0;
    if (length > MAX_COLUMNS) {
      start = Math.clamp(firstColumn - 40, 0, length - MAX_COLUMNS);
    }
    int end = Math.min(length, start + MAX_COLUMNS);
    var number = String.format("%" + digits + "d", n + 1);
    var runs = new ArrayList<Cells.Run>();
    runs.add(
        new Cells.Run(
            0,
            number,
            number.length(),
            Cells.Look.of(pick ? ink.text().withAlpha(0.9) : ink.number())));
    Optional<Color> band =
        pick ? Optional.of(ink.chosen()) : hit && !compact ? ink.line() : Optional.empty();
    int column = digits + 2;
    if (band.isPresent()) { // the gap after the number takes the band too
      runs.add(
          new Cells.Run(
              digits, "  ", 2, new Cells.Look(ink.number(), band, false, false, false, false)));
    }
    int at = start;
    while (at < end) {
      int stop = at + 1;
      var look = look(fg.get(at), bold.get(at), italic.get(at), mark.get(at), band, ink);
      while (stop < end
          && look(fg.get(stop), bold.get(stop), italic.get(stop), mark.get(stop), band, ink)
              .equals(look)) {
        stop++;
      }
      var piece = text.substring(at, stop);
      if (at == start && start > 0) {
        piece = "\u2026" + piece.substring(1);
      }
      if (stop == end && end < length) {
        piece = piece.substring(0, piece.length() - 1) + "\u2026";
      }
      runs.add(new Cells.Run(column + (at - start), piece, piece.length(), look));
      at = stop;
    }
    int used = column + (end - start);
    if (band.isPresent() && used < BLEED) {
      runs.add(
          new Cells.Run(
              used,
              " ".repeat(BLEED - used),
              BLEED - used,
              new Cells.Look(ink.text(), band, false, false, false, false)));
    }
    return new Cells.Line(runs);
  }

  private static Cells.Look look(
      Color fg, boolean bold, boolean italic, int mark, Optional<Color> band, Ink ink) {
    Optional<Color> background =
        switch (mark) {
          case 2 -> Optional.of(ink.chosenRange());
          case 1 -> Optional.of(ink.range());
          default -> band;
        };
    return new Cells.Look(fg, background, bold, italic, false, false);
  }

  /**
   * The place of {@code chunk} that a click on its row {@code row} means: a message's row its
   * problem; a line's the place on that line, else the nearest.
   */
  static References.Hit hitAt(References.Chunk chunk, int row, boolean gap) {
    var layout = rows(chunk, gap);
    var at = layout.get(Math.clamp(row, 0, layout.size() - 1));
    if (at instanceof Note note) {
      return note.hit();
    }
    int line = at instanceof Line l ? l.n() : chunk.from();
    References.Hit best = chunk.hits().getFirst();
    int away = Integer.MAX_VALUE;
    for (var h : chunk.hits()) {
      int d = line < h.line() ? h.line() - line : line > h.endLine() ? line - h.endLine() : 0;
      if (d < away) {
        away = d;
        best = h;
      }
    }
    return best;
  }

  // ---- the tab
  // -----------------------------------------------------------------------------------------

  /**
   * What the Problems tab's pill leads with, as Zed's does: the project's errors and warnings, each
   * an icon in its colour and the number; a quiet check when there are none.
   */
  static Node<Pad.Msg> problemsLead(Pad.Model m, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var c = StatusBar.project(m);
    if (!c.any()) {
      return k.icon(Icons.CHECK, 14).color(t.mutedForeground());
    }
    var parts = new ArrayList<Node.Keyed<Pad.Msg>>();
    if (c.errors() > 0) {
      parts.add(
          ui.row(
                  k.icon(Icons.CIRCLE_X, 14).color(t.destructive()),
                  k.text(String.valueOf(c.errors()), Type.SM).noWrap())
              .gap(t.space(1))
              .align(Align.CENTER)
              .key("errors"));
    }
    if (c.warnings() > 0) {
      parts.add(
          ui.row(
                  k.icon(Icons.WARNING, 14).color(t.warning()),
                  k.text(String.valueOf(c.warnings()), Type.SM).noWrap())
              .gap(t.space(1))
              .align(Align.CENTER)
              .key("warnings"));
    }
    return ui.row(parts).gap(t.space(2)).align(Align.CENTER);
  }

  /**
   * The Problems tab's title beside its counts: nothing while they say it, else that there are
   * none.
   */
  static String problemsTitle(Pad.Model m) {
    return StatusBar.project(m).any() ? "" : "No problems";
  }

  /** {@code n} {@code noun}s, the noun in the singular for one. */
  private static String count(int n, String noun) {
    return n + " " + (n == 1 ? noun : References.plural(noun));
  }

  /**
   * The header's text: {@code 151 references in 37 files}, narrowed by the filter, and what was
   * left out.
   */
  static String summary(References.View v, References.Shown s) {
    var q = v.query();
    if (q.kind() == References.Kind.PROBLEMS) { // 12 errors, 3 warnings in 4 files
      int errors = 0;
      int warnings = 0;
      int others = 0;
      for (var g : s.groups()) {
        for (var h : g.hits()) {
          var level = h.problem().map(Lsp.Diagnostic::severity).orElse(Lsp.Severity.INFO);
          if (level == Lsp.Severity.ERROR) {
            errors++;
          } else if (level == Lsp.Severity.WARNING) {
            warnings++;
          } else {
            others++;
          }
        }
      }
      var parts = new ArrayList<String>();
      if (errors > 0) {
        parts.add(count(errors, "error"));
      }
      if (warnings > 0) {
        parts.add(count(warnings, "warning"));
      }
      if (others > 0) {
        parts.add(count(others, "note"));
      }
      if (parts.isEmpty()) {
        return v.narrowing().active() ? "No problems match" : "No problems";
      }
      return String.join(", ", parts) + " in " + count(s.matchingFiles(), "file");
    }
    var out = new StringBuilder(q.count(s.matching()));
    if (q.kind() == References.Kind.INCOMING || q.kind() == References.Kind.OUTGOING) {
      if (!q.symbol().isEmpty()) {
        out.append(" of ").append(q.symbol());
      }
    } else {
      out.append(" in ")
          .append(s.matchingFiles())
          .append(s.matchingFiles() == 1 ? " file" : " files");
    }
    if (!v.filter().isBlank() && s.matching() != v.found()) {
      out.append(" (of ").append(v.found()).append(")");
    }
    return out.toString();
  }

  /** What the header says is not drawn: {@code Showing the first 2,000}. */
  static String more(References.Shown s) {
    return s.more() ? "Showing the first " + String.format(Locale.ROOT, "%,d", s.hits()) : "";
  }

  /** The keys of the list, as the field and the grids take them. */
  static Map<String, Pad.Msg> keys(int tab, boolean filterEmpty) {
    var keys = new LinkedHashMap<String, Pad.Msg>();
    keys.put("up", new References.Move(tab, -1));
    keys.put("down", new References.Move(tab, 1));
    keys.put("enter", new References.Enter(tab, References.How.OPEN));
    keys.put("mod-enter", new References.Enter(tab, References.How.SIDE));
    keys.put("escape", new References.Escape(tab));
    if (filterEmpty) {
      keys.put("left", new References.FoldSelected(tab, true));
      keys.put("right", new References.FoldSelected(tab, false));
    }
    return keys;
  }

  private static Node<Pad.Msg> severityFilter(
      Kit<Pad.Msg> k, int tab, Problems.SeverityFilter selected) {
    return k.segmented(
        severitySegment(k, tab, selected, Problems.SeverityFilter.ALL, "All"),
        severitySegment(k, tab, selected, Problems.SeverityFilter.ERRORS, "Errors"),
        severitySegment(k, tab, selected, Problems.SeverityFilter.WARNINGS, "Warnings"),
        severitySegment(k, tab, selected, Problems.SeverityFilter.NOTES, "Notes"));
  }

  private static Node<Pad.Msg> severitySegment(
      Kit<Pad.Msg> k,
      int tab,
      Problems.SeverityFilter selected,
      Problems.SeverityFilter level,
      String label) {
    return k.segment(label, selected == level, new References.FilterSeverity(tab, level));
  }

  /** The shown tab's body. */
  static Node<Pad.Msg> view(Pad.Model m, Pad.Results tab, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var v = tab.view();
    var s = References.shown(v);
    int id = tab.id();
    var syntax = m.colours(t);
    var ink = ink(t, syntax.foreground().orElse(t.foreground()));
    var code = EditorLook.face(m.prefs(), t).lineHeight(1.45f).color(ink.text());
    boolean compact = v.context() == 0;
    var chosen = References.current(v);

    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    float indent = t.space(3);
    int digits = 2;
    for (var g : s.groups()) {
      digits = Math.max(digits, String.valueOf(Math.max(1, References.lineCount(v, g))).length());
    }
    for (var g : s.groups()) {
      boolean folded = v.folded().contains(g.file());
      var key =
          new Section(
              id,
              g,
              folded,
              v.context(),
              chosen.filter(g.hits()::contains),
              digits,
              v.texts().get(g.file()),
              References.lineCount(v, g),
              ink,
              code,
              t,
              syntax,
              indent,
              v.root());
      rows.addAll(SECTIONS.get(key, x -> section(x, k)));
    }
    boolean problems = v.query().kind() == References.Kind.PROBLEMS;
    var none =
        problems
            ? (v.narrowing().active() ? "No problems match the filters" : "No problems found")
            : "Nothing to show";
    Node<Pad.Msg> body =
        rows.isEmpty()
            ? ui.column(
                    k.muted(
                        v.filter().isBlank()
                            ? none
                            : "Nothing matches \u201c" + v.filter() + "\u201d"))
                .padding(t.space(4))
            : ui.column(rows).padding(Insets.symmetric(t.space(1), t.space(2))).gap(t.space(0.25f));
    var scroller = ui.column(body).scrollY().grow(1);

    var field =
        Picking.field(
            k,
            v.filter(),
            "Filter by file or text",
            text -> new References.Filter(id, text),
            keys(id, v.filter().isEmpty()),
            "references-filter-" + id + "-" + v.ask());
    var filters =
        problems
            ? ui.row(field.grow(1), severityFilter(k, id, v.narrowing().severity()))
                .gap(t.space(2))
                .align(Align.CENTER)
            : ui.row(field.grow(1)).align(Align.CENTER);
    var more = more(s);
    var count = k.text(summary(v, s), Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1).giveUp(2);
    var tools =
        ui.row(
                k.iconButton(Icons.CHEVRONS_DOWN_UP, new References.FoldAll(id, true), Kit.Size.SM),
                k.iconButton(
                    Icons.CHEVRONS_UP_DOWN, new References.FoldAll(id, false), Kit.Size.SM),
                k.segmented(
                    k.segment("Compact", compact, new References.Context(id, 0), Kit.Size.SM),
                    k.segment(
                        "Excerpts",
                        !compact,
                        new References.Context(id, References.CONTEXT),
                        Kit.Size.SM)),
                v.query().refreshable()
                    ? k.iconButton(Icons.REFRESH, new References.Refresh(id), Kit.Size.SM)
                    : ui.row().width(0),
                pin(k, tab))
            .gap(t.space(1))
            .align(Align.CENTER);
    var head =
        ui.column(
                ui.row(
                        k.icon(problems ? Icons.WARNING : Icons.SEARCH, 14)
                            .color(t.mutedForeground()),
                        count,
                        more.isEmpty()
                            ? ui.row().width(0)
                            : k.text(more, Type.XS)
                                .color(t.mutedForeground())
                                .maxLines(1)
                                .giveUp(3),
                        v.loading()
                            ? k.text("Asking the server\u2026", Type.XS)
                                .color(t.mutedForeground())
                                .maxLines(1)
                            : ui.row().width(0),
                        ui.spacer(),
                        tools)
                    .gap(t.space(2))
                    .align(Align.CENTER),
                filters)
            .gap(t.space(1.5f))
            .padding(Insets.symmetric(t.space(2), t.space(3)));
    var root = ui.column(head, k.separator(), scroller).grow(1);
    for (var e : keys(id, true).entrySet()) {
      if (!e.getKey().equals("enter") && !e.getKey().equals("mod-enter")) {
        root = root.onKey(e.getKey(), e.getValue());
      }
    }
    return ui.column(root.key("references-" + id)).grow(1);
  }

  /**
   * What a file's rows are made of: the header and the excerpts. When the same, so are the rows,
   * which are kept for the next frame; the group and the lines are compared by identity, so a frame
   * costs a lookup a file.
   */
  record Section(
      int tab,
      References.Group group,
      boolean folded,
      int context,
      Optional<References.Hit> chosen,
      int digits,
      List<String> lines,
      int lineCount,
      Ink ink,
      Style code,
      Theme theme,
      SyntaxTheme syntax,
      float indent,
      Path root) {
    @Override
    public boolean equals(Object o) {
      return o instanceof Section e
          && tab == e.tab
          && group == e.group
          && lines == e.lines
          && folded == e.folded
          && context == e.context
          && digits == e.digits
          && chosen.equals(e.chosen)
          && ink.equals(e.ink)
          && code.equals(e.code)
          && indent == e.indent
          && root.equals(e.root)
          && theme.equals(e.theme)
          && syntax.equals(e.syntax);
    }

    @Override
    public int hashCode() {
      return Objects.hash(
          tab,
          System.identityHashCode(group),
          System.identityHashCode(lines),
          folded,
          context,
          digits,
          chosen);
    }
  }

  /**
   * The rows of the files drawn lately: most of a results tab is the same from one frame to the
   * next.
   */
  private static final Memo<Section, List<Node.Keyed<Pad.Msg>>> SECTIONS =
      new Memo<>(600, 48_000_000, s -> 400 + s.group().hits().size() * 900);

  /**
   * A file's rows: its header, and unless it is folded the excerpts, each a row that hovers and
   * follows a click.
   */
  private static List<Node.Keyed<Pad.Msg>> section(Section s, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var g = s.group();
    int id = s.tab();
    var out = new ArrayList<Node.Keyed<Pad.Msg>>();
    var name =
        g.file().getFileName() == null ? g.file().toString() : g.file().getFileName().toString();
    var shown = References.shown(s.root(), g.file());
    int slash = shown.lastIndexOf('/');
    var dir = Library.holds(g.file()) ? "" : slash > 0 ? shown.substring(0, slash) : "";
    out.add(
        k.item(
                Kit.Size.SM,
                s.folded() && s.chosen().isPresent(),
                List.of(
                    k.icon(s.folded() ? Icons.CHEVRON_RIGHT : Icons.CHEVRON_DOWN, 12)
                        .color(t.mutedForeground()),
                    PadView.fileGlyph(k, name, PadView.GLYPH),
                    k.text(Library.holds(g.file()) ? Library.label(g.file()) : name, Type.SM)
                        .fontWeight(FontWeight.MEDIUM)
                        .maxLines(1),
                    k.text(dir, Type.XS)
                        .color(t.mutedForeground())
                        .maxLines(1)
                        .keepEnd()
                        .giveUp(1)
                        .grow(1),
                    k.badge(String.valueOf(g.hits().size()), Kit.Variant.SECONDARY)))
            .onPress(new References.Fold(id, g.file()))
            .onContextMenu(a -> new Menus.ShowMenu(new Menus.Reference(id, g.hits().getFirst()), a))
            .key("file:" + g.file()));
    if (s.folded()) {
      return out;
    }
    var highlighter = Languages.highlighter(Languages.of(name), s.syntax());
    boolean compact = s.context() == 0;
    int before = -1;
    for (var c : References.chunks(g.hits(), s.lineCount(), s.context())) {
      boolean gap = !compact && before >= 0 && c.from() > before;
      before = c.to();
      var grid =
          ui.grid(cells(c, s.lines(), highlighter, s.digits(), s.ink(), s.chosen(), compact, gap))
              .style(s.code())
              .onMouse(mouse ->
                  mouse instanceof Cells.Mouse.Press p
                      ? Optional.of(
                          new References.Select(
                              id,
                              hitAt(c, p.row(), gap),
                              p.modifiers().contains(Terminals.COMMAND)
                                  ? References.How.SIDE
                                  : References.How.OPEN))
                      : Optional.empty())
              .onKey(stroke -> keyed(id, stroke));
      var card =
          k.quiet(ui.row(grid.grow(1)).padding(Insets.of(0, 0, 0, s.indent())).radius(t.radiusSm()))
              .onContextMenu(
                  a -> new Menus.ShowMenu(new Menus.Reference(id, c.hits().getFirst()), a));
      boolean chosen = s.chosen().filter(c.hits()::contains).isPresent();
      // the chosen excerpt is a new node each time it is chosen, which scrolls it into view
      out.add(
          (chosen ? card.revealed() : card)
              .key("at:" + g.file() + ":" + c.from() + (chosen ? "*" : "")));
    }
    return out;
  }

  /**
   * What a key does when a grid of the list has the keyboard: the same as in the field; the rest
   * goes on.
   */
  private static Optional<Pad.Msg> keyed(int tab, Keystroke stroke) {
    boolean plain = stroke.modifiers().isEmpty();
    return switch (stroke.key()) {
      case UP -> plain ? Optional.of(new References.Move(tab, -1)) : Optional.empty();
      case DOWN -> plain ? Optional.of(new References.Move(tab, 1)) : Optional.empty();
      case LEFT -> plain ? Optional.of(new References.FoldSelected(tab, true)) : Optional.empty();
      case RIGHT -> plain ? Optional.of(new References.FoldSelected(tab, false)) : Optional.empty();
      case ENTER ->
          Optional.of(new References.Enter(tab, plain ? References.How.OPEN : References.How.SIDE));
      case ESCAPE -> plain ? Optional.of(new References.Escape(tab)) : Optional.empty();
      default -> Optional.empty();
    };
  }

  private static Node<Pad.Msg> pin(Kit<Pad.Msg> k, Pad.Results tab) {
    var button = k.iconButton(Icons.PIN, new References.TogglePin(tab.id()), Kit.Size.SM);
    return tab.pinned() ? button.background(k.theme().selected()) : button;
  }

  // ---- the popup of a short choice
  // -------------------------------------------------------------------------

  /** The popup that lists a few places at the caret: a filter field and a row each. */
  static Node<Pad.Msg> choice(Pad.Model m, Anchor at, References.Choice c, Kit<Pad.Msg> k) {
    if (c.usages()) {
      return usages(m, at, c, k);
    }
    var ui = k.ui();
    var t = k.theme();
    var rows = c.rows();
    int selected = Math.min(c.selected(), Math.max(0, rows.size() - 1));
    var field =
        Picking.field(
            k,
            c.typed(),
            "Filter " + References.plural(c.query().noun()),
            text -> new References.ChoiceText(text),
            Map.<String, Pad.Msg>of(
                "up",
                new References.ChoiceMove(-1),
                "down",
                new References.ChoiceMove(1),
                "enter",
                new References.ChoiceEnter(),
                "escape",
                new Menus.CloseMenu()),
            "references-choice");
    Node<Pad.Msg> list =
        rows.isEmpty()
            ? k.muted("Nothing matches")
            : Picking.list(
                k,
                rows.size(),
                selected,
                (i, chosen) -> {
                  var h = rows.get(i);
                  var name =
                      h.file().getFileName() == null
                          ? h.file().toString()
                          : h.file().getFileName().toString();
                  var line = References.lineOf(c.texts(), h).strip();
                  return k.item(
                          Kit.Size.DEFAULT,
                          chosen,
                          List.of(
                              PadView.fileGlyph(k, name, PadView.GLYPH),
                              k.text(name + ":" + (h.line() + 1), Type.SM)
                                  .fontWeight(FontWeight.MEDIUM)
                                  .maxLines(1)
                                  .noWrap(),
                              k.text(line, Type.SM)
                                  .fontFamily(t.fonts().mono())
                                  .color(t.mutedForeground())
                                  .maxLines(1)
                                  .giveUp(1)
                                  .grow(1)))
                      .onPress(new References.ChoicePick(h));
                });
    float width = 560;
    int shown = Math.max(1, Picking.drawn(rows.size()));
    float height =
        2 * t.space(2)
            + k.metrics(Kit.Size.SM).height()
            + t.space(2)
            + shown * (k.metrics(Kit.Size.DEFAULT).height() + t.space(0.25f))
            + t.space(4);
    var panel =
        ui.column(
                ui.row(
                        k.text(
                                c.query().title()
                                    + (c.query().symbol().isEmpty()
                                        ? ""
                                        : " of " + c.query().symbol()),
                                Type.XS)
                            .color(t.mutedForeground())
                            .maxLines(1),
                        ui.spacer(),
                        k.text(c.query().count(c.hits().size()), Type.XS)
                            .color(t.mutedForeground())
                            .maxLines(1))
                    .align(Align.CENTER),
                field,
                list)
            .gap(t.space(2))
            .width(width)
            .padding(t.space(2))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip();
    var room = at.placement(width, height, t.space(2)).height();
    return k.popover(
        at,
        width,
        height,
        room < height ? ui.column(panel).scrollY().height(room) : panel,
        new Menus.CloseMenu());
  }

  /** The width of the usages popup. */
  static final float USAGES_WIDTH = 640;

  /** How many rows the usages popup shows before it scrolls. */
  static final int USAGES_SHOWN = 14;

  /** The key that opens the usages popup, which opens the results tab when pressed in it. */
  static final String USAGES_KEY = "mod-alt-f7";

  /**
   * The usages popup at the caret: a header that names the symbol, counts its uses and opens them
   * as a results tab, a filter field, and the first {@link References#USAGES_MAX} places under a
   * row per file, each with its line number and its line, the symbol marked.
   */
  static Node<Pad.Msg> usages(Pad.Model m, Anchor at, References.Choice c, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var bounded = c.drawn();
    var hits = bounded.hits();
    int selected = Math.min(c.selected(), Math.max(0, hits.size() - 1));
    var tab = new References.ChoiceTab();
    var field =
        Picking.field(
            k,
            c.typed(),
            "Filter usages",
            text -> new References.ChoiceText(text),
            Map.<String, Pad.Msg>of(
                "up",
                new References.ChoiceMove(-1),
                "down",
                new References.ChoiceMove(1),
                "enter",
                new References.ChoiceEnter(),
                "escape",
                new Menus.CloseMenu(),
                USAGES_KEY,
                tab),
            "usages-choice");
    var rows = new ArrayList<Node.Keyed<Pad.Msg>>();
    int index = 0;
    for (var g : bounded.groups()) {
      rows.add(usagesFile(m, g, k).key("file:" + g.file() + ":" + index));
      for (var h : g.hits()) {
        boolean chosen = index == selected;
        var row = usagesRow(c, h, chosen, k);
        rows.add((chosen ? row.revealed() : row).key("at:" + index + (chosen ? "*" : "")));
        index++;
      }
    }
    int lines = Math.min(USAGES_SHOWN, Math.max(1, rows.size()));
    float rowHeight = k.metrics(Kit.Size.SM).height() + t.space(0.25f);
    Node<Pad.Msg> list =
        hits.isEmpty()
            ? k.muted("Nothing matches")
            : ui.column(rows).gap(t.space(0.25f)).scrollY().height(lines * rowHeight);
    var title =
        ui.row(
                k.text("Usages of", Type.SM).color(t.mutedForeground()).noWrap(),
                k.text(c.query().symbol().isEmpty() ? "symbol" : c.query().symbol(), Type.SM)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .fontFamily(t.fonts().mono())
                    .maxLines(1)
                    .giveUp(1),
                k.text("(" + c.found() + ")", Type.SM).color(t.mutedForeground()).noWrap(),
                ui.spacer(),
                k.text(
                        bounded.more() > 0
                            ? "Showing " + hits.size() + ", " + bounded.more() + " more"
                            : "",
                        Type.XS)
                    .color(t.mutedForeground())
                    .noWrap(),
                k.iconButton(
                    Icons.PANEL_BOTTOM,
                    tab,
                    Kit.Size.XS,
                    "Open in Find Window  "
                        + Keystroke.parse(USAGES_KEY, Platform.current())
                            .label(Platform.current())))
            .gap(t.space(1))
            .align(Align.CENTER);
    float height =
        2 * t.space(2)
            + k.metrics(Kit.Size.XS).height()
            + k.metrics(Kit.Size.SM).height()
            + lines * rowHeight
            + 2 * t.space(2)
            + t.space(2);
    var panel =
        ui.column(title, field, list)
            .gap(t.space(2))
            .width(USAGES_WIDTH)
            .padding(t.space(2))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip();
    var room = at.placement(USAGES_WIDTH, height, t.space(2)).height();
    return k.popover(
        at,
        USAGES_WIDTH,
        height,
        room < height ? ui.column(panel).scrollY().height(room) : panel,
        new Menus.CloseMenu());
  }

  /** The row over one file's usages: its icon, its name, its folder and how many. */
  private static Node.Box<Pad.Msg> usagesFile(Pad.Model m, References.Group g, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var name =
        g.file().getFileName() == null ? g.file().toString() : g.file().getFileName().toString();
    var shown = References.shown(m.root(), g.file());
    int cut = shown.length() - name.length();
    var folder = cut > 0 ? shown.substring(0, Math.max(0, cut - 1)) : "";
    return ui.row(
            PadView.fileGlyph(k, name, PadView.GLYPH),
            k.text(name, Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1).noWrap(),
            k.text(folder, Type.XS).color(t.mutedForeground()).maxLines(1).keepEnd().giveUp(1),
            ui.spacer(),
            k.text(String.valueOf(g.hits().size()), Type.XS).color(t.mutedForeground()).noWrap())
        .gap(t.space(1.5f))
        .align(Align.CENTER)
        .height(k.metrics(Kit.Size.SM).height())
        .padding(Insets.of(0, t.space(4), 0, t.space(2)));
  }

  /** One usage: its line number, then its line with the symbol marked. */
  private static Node.Box<Pad.Msg> usagesRow(
      References.Choice c, References.Hit h, boolean chosen, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var mono = t.fonts().mono();
    var cut = References.marked(References.lineOf(c.texts(), h), h, USAGES_CONTEXT);
    var before = k.text(cut.before(), Type.SM).fontFamily(mono).color(t.mutedForeground()).noWrap();
    var name =
        ui.row(
                k.text(cut.name(), Type.SM)
                    .fontFamily(mono)
                    .fontWeight(FontWeight.SEMI_BOLD)
                    .color(t.foreground())
                    .noWrap())
            .background(t.info().withAlpha(0.30))
            .radius(t.radiusSm());
    var after =
        k.text(cut.after(), Type.SM)
            .fontFamily(mono)
            .color(t.mutedForeground())
            .maxLines(1)
            .giveUp(1)
            .grow(1);
    return k.item(
            Kit.Size.SM,
            chosen,
            List.of(
                k.text(String.valueOf(h.line() + 1), Type.XS)
                    .fontFamily(mono)
                    .color(t.mutedForeground())
                    .noWrap()
                    .width(t.space(9)),
                ui.row(before, name, after).align(Align.CENTER).grow(1).width(0)))
        .onPress(new References.ChoicePick(h));
  }

  /** The most characters the usages popup shows before a marked name. */
  static final int USAGES_CONTEXT = 48;

  /** The menu entries of a place in a list. */
  static List<MenuEntry<Pad.Msg>> entries(Pad.Model m, int tab, References.Hit hit) {
    var out = new ArrayList<MenuEntry<Pad.Msg>>();
    var line =
        References.find(m, tab).map(r -> References.lineOf(r.view().texts(), hit)).orElse("");
    out.add(
        MenuEntry.<Pad.Msg>item("Open", new References.Select(tab, hit, References.How.OPEN))
            .shortcut("\u21a9"));
    out.add(
        MenuEntry.<Pad.Msg>item(
                "Open to the Side", new References.Select(tab, hit, References.How.SIDE))
            .shortcut("\u2318\u21a9"));
    out.add(MenuEntry.<Pad.Msg>separator());
    out.add(MenuEntry.<Pad.Msg>item("Copy Path", new Menus.Copy(hit.file().toString())));
    out.add(
        MenuEntry.<Pad.Msg>item(
            "Copy Relative Path", new Menus.Copy(References.shown(m.root(), hit.file()))));
    out.add(
        MenuEntry.<Pad.Msg>item("Copy Line", new Menus.Copy(line.strip()))
            .enabled(!line.isBlank()));
    return out;
  }
}
