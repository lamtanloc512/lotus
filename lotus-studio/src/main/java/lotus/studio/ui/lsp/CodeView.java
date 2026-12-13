package lotus.studio.ui.lsp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lotus.api.Align;
import lotus.api.Color;
import lotus.api.FontWeight;
import lotus.api.Ghost;
import lotus.api.Highlighter;
import lotus.api.Icon;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.api.Rope;
import lotus.api.Squiggle;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.api.Tint;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Motion;
import lotus.kit.SymbolIcons;
import lotus.kit.SyntaxTheme;
import lotus.kit.Theme;
import lotus.kit.Type;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.editor.text.Occurrences;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.domain.lsp.Popup;
import lotus.studio.domain.markdown.Markdown;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.ui.editor.EditorLook;
import lotus.studio.ui.markdown.MarkdownView;

/**
 * What the language servers give the editor, drawn: the problems underlined, the hooks that ask for
 * completions and hover cards, and the popup over the shown editor (the completion list, with the
 * chosen row's documentation beside it, or the hover card). Pure view.
 */
public final class CodeView {

  private CodeView() {}

  /** How wide the card of a chosen completion's documentation is, beside the list. */
  static final float DOC_WIDTH = 340;

  /** How tall that card may grow before it scrolls. */
  static final float DOC_HEIGHT = 240;

  /** The hover card's width, at most. */
  private static final float CARD_WIDTH = 520;

  /** The hover card's height, at most: a taller one scrolls. */
  private static final float CARD_HEIGHT = 360;

  /** The longest note written after a line, in characters. */
  private static final int NOTE_LENGTH = 120;

  /**
   * The problems the editor shows: those at least as serious as {@code most} ({@code
   * diagnostics_max_severity}): {@code all}, {@code off}, or a severity's name.
   */
  static List<Lsp.Diagnostic> shownProblems(List<Lsp.Diagnostic> all, String most) {
    if (most.equals("all")) {
      return all;
    }
    if (most.equals("off")) {
      return List.of();
    }
    var least = Lsp.Severity.valueOf(most.toUpperCase(Locale.ROOT));
    return all.stream().filter(x -> x.severity().ordinal() <= least.ordinal()).toList();
  }

  /** Each line's most serious problem, its message's first line, to write after the line. */
  static List<Ghost> notes(List<Lsp.Diagnostic> problems, Rope text, Theme t) {
    return problems.stream()
        .sorted(Comparator.comparingInt(x -> x.severity().ordinal()))
        .map(x -> {
          var message = x.message().strip().lines().findFirst().orElse("");
          if (message.length() > NOTE_LENGTH) {
            message = message.substring(0, NOTE_LENGTH - 1) + "\u2026";
          }
          return new Ghost(
              Math.min(Lsp.index(text, x.span().start()), text.length()),
              message,
              color(x.severity(), t).withAlpha(0.8));
        })
        .filter(g -> !g.text().isEmpty())
        .toList();
  }

  /** The most lines of a card's text drawn. */
  private static final int DOC_LINES = 400;

  /**
   * {@code editor} of {@code d} with its problems underlined, the selection's text marked where
   * else it stands ({@code selection_highlight}) or else the caret symbol's other uses; in the
   * focused pane also the hooks for completion and hover, the hovered name tinted, and the keys a
   * popup takes from it.
   */
  public static Node.Editor<Message> decorate(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, Theme t, boolean focused) {
    var squiggles = new ArrayList<Squiggle>();
    var o = s.inUse().options();
    var shown = shownProblems(s.lsp().of(d.file()), o.text("diagnostics_max_severity"));
    for (var p : shown) {
      int from = Lsp.index(d.text(), p.span().start());
      int to = Math.max(from, Lsp.index(d.text(), p.span().end()));
      squiggles.add(new Squiggle(new TextRange(from, to), color(p.severity(), t)));
    }
    editor = editor.squiggles(squiggles);
    if (o.bool("diagnostics.inline.enabled")) {
      editor = editor.notes(notes(shown, d.text(), t));
    }
    var same =
        o.bool("selection_highlight")
            ? Occurrences.cached(d.text(), d.caret().start(), d.caret().end())
            : List.<TextRange>of();
    var uses = CodeRules.highlightMarks(s.lsp(), d);
    if (!same.isEmpty()) {
      editor =
          editor.marks(
              same, Style.empty().background(t.info().withAlpha(t.darkMode() ? 0.22 : 0.16)));
    } else if (!uses.isEmpty()) {
      editor = editor.marks(uses, Style.empty().background(t.muted()));
    }
    if (!focused) {
      return editor;
    }
    if (o.bool("hover_popover_enabled")) {
      editor = editor.onHover(LspMessage.Hovered::new).onHoverMove(LspMessage.HoverMoved::new);
    }
    editor =
        editor
            .onCaretAt(LspMessage.CaretAt::new)
            .onCommandClick(LspMessage.CommandClicked::new)
            .onCommandOver(LspMessage.LinkOver::new)
            .link(
                s.lsp()
                    .link()
                    .filter(l -> l.file().equals(d.file()) && l.text() == d.text())
                    .map(LspState.Link::range),
                Style.empty().color(t.info()))
            .tint(
                CodeRules.hover(s.lsp())
                    .filter(h -> h.file().equals(d.file()))
                    .flatMap(Popup.Hover::tinted)
                    .map(r -> new Tint(r, t.info().withAlpha(0.18))));
    return editor;
  }

  /** The keys the popup over {@code d} takes from its editor, if one is shown. */
  public static Map<String, Message> captures(Studio s, Tab.Doc d) {
    var popup = s.lsp().popup().filter(p -> p.file().equals(d.file()));
    var keys = new HashMap<String, Message>();
    if (popup.isEmpty()) {
      return Map.of();
    }
    switch (popup.get()) {
      case Popup.Completions list ->
          keys.putAll(
              Map.of(
                  "up",
                  new LspMessage.Move(-1),
                  "down",
                  new LspMessage.Move(1),
                  "enter",
                  new LspMessage.Accept(),
                  "tab",
                  new LspMessage.Accept(),
                  "escape",
                  new LspMessage.Dismiss()));
      case Popup.Hover h when h.visible() -> keys.put("escape", new LspMessage.Dismiss());
      case Popup.Signature sig -> keys.put("escape", new LspMessage.Dismiss());
      case Popup.Actions actions ->
          keys.putAll(
              Map.of(
                  "up",
                  new LspMessage.ActionMove(-1),
                  "down",
                  new LspMessage.ActionMove(1),
                  "enter",
                  new LspMessage.ActionPick(Optional.empty()),
                  "tab",
                  new LspMessage.ActionPick(Optional.empty()),
                  "escape",
                  new LspMessage.Dismiss()));
      default -> {}
    }
    return Map.copyOf(keys);
  }

  /** The colour a problem of {@code s} is underlined in. */
  public static Color color(Lsp.Severity s, Theme t) {
    return switch (s) {
      case ERROR -> t.destructive();
      case WARNING -> t.warning();
      case INFO, HINT -> t.info();
    };
  }

  private static Icon icon(Lsp.Severity s) {
    return switch (s) {
      case ERROR -> Icons.X;
      case WARNING -> Icons.WARNING;
      case INFO, HINT -> Icons.INFO;
    };
  }

  /**
   * The code's font: its family, weight and size as the editor draws them ({@code
   * buffer_font_family}, {@code buffer_font_weight}, the code size), for the text of the cards over
   * it.
   */
  static Style codeFont(Studio s, Theme t) {
    return EditorLook.face(s.inUse(), t).lineHeight(1.5f);
  }

  /** The popup over the shown editor, as a layer of the window, if one shows. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var popup = s.lsp().popup();
    var doc = FindRules.doc(s);
    if (popup.isEmpty() || doc.isEmpty() || !popup.get().file().equals(doc.get().file())) {
      return Optional.empty();
    }
    var d = doc.get();
    var syntax = s.syntax();
    return switch (popup.get()) {
      case Popup.Completions list -> {
        var shown = CodeRules.shown(list, d);
        if (shown.isEmpty()) {
          yield Optional.empty();
        }
        int n = Math.min(CodeRules.SHOWN, shown.size());
        int first = Math.clamp(list.selected() - n + 1, 0, Math.max(0, shown.size() - n));
        var rows = new ArrayList<Node.Keyed<Message>>();
        for (int i = first; i < first + n; i++) {
          var c = shown.get(i);
          boolean chosen = i == list.selected();
          var row =
              k.item(
                      Kit.Size.DEFAULT,
                      chosen,
                      List.of(
                          k.icon(kindIcon(c.kind()), 14).color(kindColor(c.kind(), t)),
                          k.text(c.label(), Type.SM)
                              .style(EditorLook.face(s.inUse(), t))
                              .color(t.foreground())
                              .maxLines(1)
                              .grow(1),
                          k.text(c.detail(), Type.XS)
                              .color(t.mutedForeground())
                              .maxLines(1)
                              .maxWidth(180)))
                  .onPress(new LspMessage.AcceptAt(i));
          rows.add(row.key(c.label() + "#" + i));
        }
        float width = 420;
        float height = n * k.metrics(Kit.Size.DEFAULT).height() + 10;
        var panel =
            ui.column(rows)
                .width(width)
                .padding(Insets.all(4))
                .radius(t.radiusMd())
                .border(1, t.border())
                .background(t.card())
                .shadow(k.shadowLg())
                .clip();
        var chosen = list.selected() < shown.size() ? shown.get(list.selected()) : null;
        if (chosen == null || chosen.doc().isBlank()) {
          yield Optional.of(k.popover(list.at(), width, height, panel, new LspMessage.Dismiss()));
        }
        var font = codeFont(s, t);
        var parts = new ArrayList<Node.Keyed<Message>>();
        if (!chosen.detail().isBlank()) {
          parts.add(
              k.text(chosen.detail(), Type.SM)
                  .style(font)
                  .color(t.mutedForeground())
                  .key("detail"));
        }
        parts.add(markdown(chosen.doc(), font, syntax, k).key("doc"));
        var docs =
            ui.column(parts)
                .gap(t.space(2))
                .width(DOC_WIDTH)
                .maxHeight(Math.max(height, DOC_HEIGHT))
                .scrollY()
                .padding(Insets.all(t.space(3)))
                .radius(t.radiusMd())
                .border(1, t.border())
                .background(t.card())
                .shadow(k.shadowLg())
                .selectable()
                .key("completion-doc");
        var both = ui.row(panel.key("completion-list"), docs).gap(t.space(1)).align(Align.START);
        yield Optional.of(
            k.popover(
                list.at(),
                width + t.space(1) + DOC_WIDTH,
                Math.max(height, DOC_HEIGHT),
                both,
                new LspMessage.Dismiss()));
      }
      case Popup.Hover hover ->
          hover.visible()
              ? Optional.of(hoverCard(hover, codeFont(s, t), syntax, k))
              : Optional.empty();
      case Popup.Signature sig -> Optional.of(signatureCard(sig, codeFont(s, t), syntax, k));
      case Popup.Actions actions -> Optional.of(actionList(actions, k));
      case Popup.Choose choose -> Optional.of(ReferencesView.choice(s, choose, k));
    };
  }

  /** The signature card: its label in the code font, then its documentation. */
  private static Node<Message> signatureCard(
      Popup.Signature shown, Style font, SyntaxTheme syntax, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var doc = shown.signature().doc();
    var parts = new ArrayList<Node.Keyed<Message>>();
    parts.add(
        k.text(shown.signature().label(), Type.SM).style(font).color(t.foreground()).key("label"));
    if (!doc.isEmpty()) {
      var lines = doc.lines().toList();
      var cut = lines.size() > 12 ? String.join("\n", lines.subList(0, 12)) + "\n\u2026" : doc;
      parts.add(k.separator().key("sep"));
      parts.add(markdown(cut, font, syntax, k).key("doc"));
    }
    float width = 480;
    var panel =
        ui.column(parts)
            .gap(t.space(2))
            .width(width)
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var place = shown.at().place(width, Math.min(320, 40 + 22 * doc.lines().count()), t.space(2));
    return ui.column(ui.row(panel)).padding(Insets.of(place[1], 0, 0, place[0])).passThrough(true);
  }

  /**
   * The code action list, built as the completion list is: a row each, the chosen one raised, a
   * click picks.
   */
  private static Node<Message> actionList(Popup.Actions list, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    int n = Math.min(CodeRules.SHOWN, list.all().size());
    int first = Math.clamp(list.selected() - n + 1, 0, Math.max(0, list.all().size() - n));
    var rows = new ArrayList<Node.Keyed<Message>>();
    for (int i = first; i < first + n; i++) {
      var a = list.all().get(i);
      var row =
          k.item(
                  Kit.Size.DEFAULT,
                  i == list.selected(),
                  List.of(
                      k.icon(a.quickFix() ? Icons.ZAP : Icons.SPARKLES, 14)
                          .color(a.quickFix() ? t.warning() : t.mutedForeground()),
                      k.text(a.title(), Type.SM).color(t.foreground()).maxLines(1).grow(1)))
              .onPress(new LspMessage.ActionPick(Optional.of(i)));
      rows.add(row.key(a.title() + "#" + i));
    }
    float width = 420;
    float height = n * k.metrics(Kit.Size.DEFAULT).height() + 10;
    var panel =
        ui.column(rows)
            .width(width)
            .padding(Insets.all(4))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .clip();
    return k.popover(list.at(), width, height, panel, new LspMessage.Dismiss());
  }

  /**
   * The rename bar over the editor while a rename is asked: the name now, a field for the new one
   * opened with it selected, Enter renames and Escape closes; drawn as the editor's other bars are.
   */
  public static Optional<Node<Message>> renameBar(Studio s, Kit<Message> k) {
    var r = s.lsp().renaming();
    if (r.isEmpty()) {
      return Optional.empty();
    }
    var ui = k.ui();
    var t = k.theme();
    var text = r.get().text();
    var was =
        Lsp.wordAt(text, Lsp.index(text, r.get().at()))
            .map(w -> text.slice(w.start(), w.end()).toString())
            .orElse(r.get().name());
    var editor =
        ui.editor(r.get().name(), n -> (Message) new LspMessage.RenameText(n))
            .label("New name")
            .lineNumbers(false)
            .autofocus(true)
            .captures(
                Map.<String, Message>of(
                    "enter",
                    new LspMessage.RenameConfirm(),
                    "escape",
                    new LspMessage.RenameCancel()))
            .select(new TextRange(0, r.get().name().length()), r.get().at());
    var field = k.framed(k.lineEditor(editor, Kit.Size.SM).key("rename-text"), Kit.Size.SM);
    var bar =
        ui.row(
                k.text("Rename " + was + " to", Type.SM).fontWeight(FontWeight.MEDIUM).maxLines(1),
                field.grow(1),
                k.button(
                    "Rename",
                    (Message) new LspMessage.RenameConfirm(),
                    Kit.Variant.PRIMARY,
                    Kit.Size.SM),
                k.button(
                    "Cancel",
                    (Message) new LspMessage.RenameCancel(),
                    Kit.Variant.GHOST,
                    Kit.Size.SM))
            .gap(t.space(2))
            .align(Align.CENTER)
            .onKey("enter", new LspMessage.RenameConfirm());
    return Optional.of(
        ui.column(
                ui.column(bar)
                    .padding(Insets.symmetric(t.space(2), t.space(3)))
                    .background(t.card()),
                k.separator())
            .enter(Motion.drop())
            .key("rename"));
  }

  /**
   * The hover card: problems, then the server's text read as Markdown, in the code's font, in a
   * column that scrolls past {@link #CARD_HEIGHT}. Unlike the other popups it takes the pointer, so
   * it can be read, scrolled, clicked and selected, and a copy button takes the whole text; the
   * layer around it still lets the pointer through to the code.
   */
  private static Node<Message> hoverCard(
      Popup.Hover hover, Style font, SyntaxTheme syntax, Kit<Message> k) {
    var ui = k.ui();
    var t = k.theme();
    var parts = new ArrayList<Node.Keyed<Message>>();
    for (var p : hover.problems()) {
      parts.add(
          ui.row(
                  k.icon(icon(p.severity()), 14).color(color(p.severity(), t)),
                  k.text(
                          p.message() + (p.source().isEmpty() ? "" : "  (" + p.source() + ")"),
                          Type.SM)
                      .style(font)
                      .color(t.foreground())
                      .grow(1))
              .gap(t.space(2))
              .key("p" + parts.size()));
    }
    if (!hover.text().isEmpty()) {
      if (!parts.isEmpty()) {
        parts.add(k.separator().key("sep"));
      }
      parts.add(markdown(hover.text(), font, syntax, k).key("doc"));
    }
    var copied = new ArrayList<String>();
    hover.problems().forEach(p -> copied.add(p.message()));
    if (!hover.text().isEmpty()) {
      copied.add(Markdown.shownBlocks(Markdown.read(hover.text())));
    }
    if (!copied.isEmpty()) {
      var copy =
          k.iconButton(
                  Icons.COPY,
                  (Message) new PanelMessage.Copy(String.join("\n\n", copied)),
                  Kit.Size.XS)
              .key("copy");
      var first = parts.removeFirst();
      parts.addFirst(
          ui.row(ui.column(first).width(0).grow(1), copy)
              .gap(t.space(2))
              .align(Align.START)
              .key("first"));
    }
    float margin = t.space(2);
    float width = Math.min(CARD_WIDTH, hover.at().width() - 2 * margin);
    var panel =
        ui.column(parts)
            .gap(t.space(2))
            .width(width)
            .maxHeight(CARD_HEIGHT)
            .scrollY()
            .padding(Insets.all(t.space(3)))
            .radius(t.radiusMd())
            .border(1, t.border())
            .background(t.card())
            .shadow(k.shadowLg())
            .passThrough(false)
            .selectable()
            .onHoverChange(LspMessage.CardOver::new)
            .enter(Motion.pop())
            .exit(Motion.leave(Motion.pop()));
    var at = hover.at();
    var guess =
        Math.min(
            CARD_HEIGHT, 40 + 22 * hover.text().lines().count() + 24 * hover.problems().size());
    var place = at.place(width, guess, margin);
    var layer =
        place[1] >= at.y() + at.spanY()
            ? ui.column(ui.row(panel)).padding(Insets.of(place[1], 0, 0, place[0]))
            : ui.column(ui.spacer(), ui.row(panel))
                .padding(Insets.of(0, 0, at.height() - at.y() + 4, place[0]));
    return layer.passThrough(true);
  }

  /**
   * Card text drawn from {@link Markdown#read}: a link in the link colour that sends {@link
   * LspMessage.OpenLink}, code as the editor shows it ({@link #fence}).
   */
  static Node<Message> markdown(String text, Style font, SyntaxTheme syntax, Kit<Message> k) {
    var t = k.theme();
    var lines = text.lines().toList();
    var cut =
        lines.size() > DOC_LINES ? String.join("\n", lines.subList(0, DOC_LINES)) + "\n…" : text;
    var look =
        new MarkdownView.Look(
            Type.SM, (f, i) -> fence(f, font, syntax, k), LspMessage.OpenLink::new, font);
    return MarkdownView.blocks(Markdown.read(cut), look, k).gap(t.space(2));
  }

  /**
   * A fenced block of a card in the code's font and the editor's syntax colours on the editor's
   * ground, its long lines wrapping between words.
   */
  static Node<Message> fence(Markdown.Fence f, Style font, SyntaxTheme syntax, Kit<Message> k) {
    var t = k.theme();
    var ink = syntax.foreground().orElse(t.foreground());
    var highlighter = Languages.highlighter(Languages.ofFence(f.language()), syntax);
    var rows = new ArrayList<Node.Keyed<Message>>();
    int state = Highlighter.START;
    var lines = f.text().split("\n", -1);
    for (int n = 0; n < lines.length; n++) {
      var line = highlighter.line(lines[n], state);
      state = line.end();
      rows.add(codeLine(lines[n], line.tokens(), font, ink, k).key(n));
    }
    return k.ui()
        .column(rows)
        .padding(Insets.all(t.space(2)))
        .radius(t.radiusSm())
        .background(syntax.background().orElse(t.muted()));
  }

  /**
   * One line of code in a wrapping row of pieces: a piece ends where its colour changes, after a
   * space, a dot or a comma, and before a parenthesis, so a long qualified name breaks between its
   * parts; the line's indent is a piece of its own.
   */
  private static Node<Message> codeLine(
      String line, List<Highlighter.Token> tokens, Style font, Color ink, Kit<Message> k) {
    var styles = new Style[line.length()];
    for (var token : tokens) {
      for (int i = token.start(); i < Math.min(token.end(), line.length()); i++) {
        styles[i] = token.style();
      }
    }
    var pieces = new ArrayList<Node.Keyed<Message>>();
    int indent = 0;
    while (indent < line.length() && line.charAt(indent) == ' ') {
      indent++;
    }
    if (indent > 0) {
      pieces.add(codeRun(line.substring(0, indent), null, font, ink, k).key(0));
    }
    int i = indent;
    while (i < line.length()) {
      int j = i + 1;
      while (j < line.length() && !codeBreak(line, styles, j)) {
        j++;
      }
      while (j < line.length() && line.charAt(j) == ' ') {
        j++;
      }
      pieces.add(codeRun(line.substring(i, j), styles[i], font, ink, k).key(pieces.size()));
      i = j;
    }
    if (pieces.isEmpty()) {
      pieces.add(codeRun(" ", null, font, ink, k).key(0));
    }
    return k.ui().row(pieces).wraps();
  }

  private static boolean codeBreak(String line, Style[] styles, int j) {
    char before = line.charAt(j - 1);
    return styles[j] != styles[j - 1]
        || before == ' '
        || before == '.'
        || before == ','
        || line.charAt(j) == '(';
  }

  private static Node.Text<Message> codeRun(
      String text, Style style, Style font, Color ink, Kit<Message> k) {
    var run = k.text(text, Type.SM).style(font).color(ink);
    return style == null ? run : run.style(style);
  }

  private static Icon kindIcon(Lsp.Kind kind) {
    return switch (kind) {
      case METHOD, FUNCTION -> SymbolIcons.METHOD;
      case FIELD -> SymbolIcons.FIELD;
      case PROPERTY -> SymbolIcons.PROPERTY;
      case VARIABLE -> SymbolIcons.VARIABLE;
      case CONSTANT -> SymbolIcons.CONSTANT;
      case CLASS -> SymbolIcons.CLASS;
      case INTERFACE -> SymbolIcons.INTERFACE;
      case MODULE -> SymbolIcons.NAMESPACE;
      case KEYWORD -> SymbolIcons.KEYWORD;
      case SNIPPET -> SymbolIcons.SNIPPET;
      case OTHER -> SymbolIcons.MISC;
    };
  }

  private static Color kindColor(Lsp.Kind kind, Theme t) {
    return switch (kind) {
      case METHOD, FUNCTION -> t.info();
      case CLASS, INTERFACE, MODULE -> t.warning();
      case FIELD, PROPERTY, VARIABLE, CONSTANT -> t.success();
      default -> t.mutedForeground();
    };
  }
}
