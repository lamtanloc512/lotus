package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Color;
import lotus.api.Delta;
import lotus.api.FoldRanges;
import lotus.api.Inlay;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Paints;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.kit.SyntaxTheme;
import lotus.pad.lsp.Lsp;
import lotus.pad.syntax.Languages;

/**
 * What the language servers add to the shown text besides its problems: inlay hints ({@code
 * textDocument/inlayHint}), drawn as {@link Inlay}s, semantic tokens ({@code
 * textDocument/semanticTokens/full}), whose names are painted ({@link Paints}) over the
 * highlighter's colours in the syntax theme's colour for their TextMate scope ({@link #scope}), and
 * folding ranges ({@code textDocument/foldingRange}), which the editor folds by instead of by
 * indentation ({@link FoldRanges}, ADR 0120).
 *
 * <p>It follows the editor as the outline does: once the shown text rests ({@link #REST}) and the
 * answers are not for it, the server is asked again, every question in one command. Meanwhile the
 * last answers stay, carried through each edit ({@link Entry#moved}): what an edit replaced is
 * dropped, what follows it moves with the text, and the folding ranges move by the lines the edit
 * added ({@link FoldRanges#edited}). An answer for a text that is no longer the one asked about is
 * dropped. A server still starting that answers with nothing is asked again a little later ({@link
 * #RETRY}).
 *
 * <p>It also answers the editor's Expand Selection ({@link Expand}): the places it asks about go to
 * the server as one {@code textDocument/selectionRange} question, and the answer goes back to the
 * editor once ({@link Grown}); a file no server serves, or a question that fails, is answered with
 * no ranges, so the editor grows by its own rules.
 *
 * <p>State, update and the decorations are pure; the server is asked in commands, through {@link
 * LanguagePort}.
 */
final class Decor {

  private Decor() {}

  /** How long the text must rest before it is asked about. */
  static final Duration REST = Duration.ofMillis(300);

  /**
   * How long to wait before asking again a server that is still starting and answered with nothing.
   */
  static final Duration RETRY = Duration.ofSeconds(2);

  // ---- the pure part
  // ------------------------------------------------------------------------------

  /**
   * A hint placed in a text.
   *
   * @param at the index it stands before
   * @param hint what the server said
   */
  record Placed(int at, Lsp.Hint hint) {}

  /**
   * A name a server classed, placed in a text.
   *
   * @param start where it starts
   * @param end where it ends
   * @param scope its TextMate scope ({@link #scope})
   */
  record Mark(int start, int end, String scope) {}

  /**
   * One document's answers.
   *
   * @param text the text {@code hints} and {@code marks} are placed in
   * @param fresh whether the answers were made for {@code text} (else they were carried through
   *     edits)
   * @param asking the text a question is waiting for, if one is
   * @param hints the inlay hints, by index
   * @param marks the classed names, sorted, not overlapping
   * @param folds the folding ranges, by line
   */
  record Entry(
      Rope text,
      boolean fresh,
      Optional<Rope> asking,
      List<Placed> hints,
      List<Mark> marks,
      FoldRanges folds) {
    Entry {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(folds, "folds");
      hints = List.copyOf(hints);
      marks = List.copyOf(marks);
    }

    static Entry empty(Rope text) {
      return new Entry(text, false, Optional.empty(), List.of(), List.of(), FoldRanges.NONE);
    }

    Entry asking(Optional<Rope> a) {
      return new Entry(text, fresh, a, hints, marks, folds);
    }

    /**
     * The answers carried to {@code after}, an edit of {@code text}: a hint inside or at the edges
     * of what the edit replaced, and a mark that touches it, are dropped; what follows moves with
     * the text; the folding ranges move by the lines the edit added ({@link FoldRanges#edited}).
     * Not fresh. Laws ({@code DecorLawsTest}): every hint and mark kept is over the same characters
     * as before; a text that did not change keeps them all; a folding range wholly before or after
     * the edit heads the same line of text as before.
     */
    Entry moved(Rope after) {
      if (after == text) {
        return this;
      }
      var delta = Delta.diff(text, after);
      if (delta.isIdentity()) {
        return new Entry(after, fresh, asking, hints, marks, folds);
      }
      var r = delta.replacements().getFirst();
      int shift = r.text().length() - (r.to() - r.from());
      var keptHints = new ArrayList<Placed>(hints.size());
      for (var h : hints) {
        if (h.at() < r.from()) {
          keptHints.add(h);
        } else if (h.at() > r.to()) {
          keptHints.add(new Placed(h.at() + shift, h.hint()));
        }
      }
      var keptMarks = new ArrayList<Mark>(marks.size());
      for (var k : marks) {
        if (k.end() < r.from()) {
          keptMarks.add(k);
        } else if (k.start() > r.to()) {
          keptMarks.add(new Mark(k.start() + shift, k.end() + shift, k.scope()));
        }
      }
      return new Entry(after, false, asking, keptHints, keptMarks, folds.edited(text, after));
    }
  }

  /**
   * The server's answer to an editor's Expand Selection.
   *
   * @param doc the document it is about
   * @param ranges the answer
   */
  record Grown(int doc, SelectionRanges ranges) {}

  /**
   * The answers of each open document, by its id, and the last answer to Expand Selection.
   *
   * @param docs each open document's answers
   * @param grown the last answer to an editor's Expand Selection, until the next
   * @param trees what Tree-sitter read of the documents ({@link Trees})
   */
  record State(Map<Integer, Entry> docs, Optional<Grown> grown, Trees.State trees) {
    State {
      docs = Map.copyOf(docs);
      Objects.requireNonNull(grown, "grown");
      Objects.requireNonNull(trees, "trees");
    }

    State(Map<Integer, Entry> docs) {
      this(docs, Optional.empty(), Trees.State.EMPTY);
    }

    static final State EMPTY = new State(Map.of());

    State grown(Grown g) {
      return new State(docs, Optional.of(g), trees);
    }

    State trees(Trees.State t) {
      return new State(docs, grown, t);
    }

    Optional<Entry> of(int doc) {
      return Optional.ofNullable(docs.get(doc));
    }

    /**
     * With document {@code doc}'s entry {@code e}; documents no longer open ({@code open}) are
     * dropped.
     */
    State with(int doc, Entry e, Set<Integer> open) {
      var next = new HashMap<Integer, Entry>();
      for (var x : docs.entrySet()) {
        if (open.contains(x.getKey())) {
          next.put(x.getKey(), x.getValue());
        }
      }
      next.put(doc, e);
      return new State(next, grown.filter(g -> open.contains(g.doc())), trees);
    }
  }

  /** What the server answered, before it is placed in a text. */
  record Answer(List<Lsp.Hint> hints, List<Lsp.Token> tokens, List<Lsp.Folding> folds) {
    Answer {
      hints = List.copyOf(hints);
      tokens = List.copyOf(tokens);
      folds = List.copyOf(folds);
    }

    Answer(List<Lsp.Hint> hints, List<Lsp.Token> tokens) {
      this(hints, tokens, List.of());
    }

    boolean isEmpty() {
      return hints.isEmpty() && tokens.isEmpty() && folds.isEmpty();
    }
  }

  /**
   * {@code answer} placed in {@code text}, a document's text whose lines end with {@code \n} alone.
   * Hints past the text are dropped, tokens of a type with no scope too; marks are cut to their
   * line and keep their order. Pure.
   */
  static Entry placed(Rope text, Answer answer) {
    var hints = new ArrayList<Placed>(answer.hints().size());
    for (var h : answer.hints()) {
      if (h.at().line() < text.lineCount()) {
        hints.add(new Placed(Lsp.indexInLines(text, h.at()), h));
      }
    }
    hints.sort(Comparator.comparingInt(Placed::at));
    var marks = new ArrayList<Mark>(answer.tokens().size());
    int reached = 0;
    for (var t : answer.tokens()) {
      var scope = scope(t.type(), t.modifiers());
      if (scope.isEmpty() || t.line() >= text.lineCount() || t.length() == 0) {
        continue;
      }
      int start = Math.max(reached, Lsp.indexInLines(text, new Lsp.Pos(t.line(), t.character())));
      int end = Math.min(start + t.length(), text.lineEnd(t.line()));
      if (end > start) {
        marks.add(new Mark(start, end, scope.get()));
        reached = end;
      }
    }
    return new Entry(text, true, Optional.empty(), hints, marks, folds(text, answer.folds()));
  }

  /** {@code folds} as ranges of {@code text}'s lines: those past its last line cut to it. Pure. */
  static FoldRanges folds(Rope text, List<Lsp.Folding> folds) {
    var out = new ArrayList<FoldRanges.Range>(folds.size());
    int last = text.lineCount() - 1;
    for (var f : folds) {
      int end = Math.min(f.end(), last);
      if (f.start() >= 0 && end > f.start()) {
        out.add(new FoldRanges.Range(f.start(), end));
      }
    }
    return FoldRanges.of(out);
  }

  /**
   * The TextMate scope a token of {@code type} with {@code modifiers} is coloured as; empty for
   * what the highlighter colours itself (keywords, comments, strings, numbers, operators) and for a
   * type it does not know. Pure.
   */
  static Optional<String> scope(String type, List<String> modifiers) {
    boolean constant = modifiers.contains("readonly");
    return Optional.ofNullable(
        switch (type) {
          case "namespace" -> "entity.name.namespace";
          case "type" -> "entity.name.type";
          case "class" -> "entity.name.type.class";
          case "enum" -> "entity.name.type.enum";
          case "interface" -> "entity.name.type.interface";
          case "struct" -> "entity.name.type.struct";
          case "typeParameter" -> "entity.name.type.parameter";
          case "parameter" -> "variable.parameter";
          case "variable" -> constant ? "variable.other.constant" : "variable.other.readwrite";
          case "property" ->
              constant ? "variable.other.constant.property" : "variable.other.property";
          case "enumMember" -> "variable.other.enummember";
          case "event" -> "variable.other.event";
          case "function" -> "entity.name.function";
          case "method" -> "entity.name.function.member";
          case "macro" -> "entity.name.function.preprocessor";
          case "decorator" -> "entity.name.function.decorator";
          case "label" -> "entity.name.label";
          default -> null;
        });
  }

  // ---- messages
  // ------------------------------------------------------------------------------------

  /** Messages of the servers' decorations. */
  sealed interface Msg extends Pad.Msg permits Due, Answered, Expand, Expanded {}

  /** Document {@code doc}'s editor asks for the ranges Expand Selection grows through. */
  record Expand(int doc, SelectionRanges.Ask ask) implements Msg {}

  /** The answer to document {@code doc}'s Expand Selection. */
  record Expanded(int doc, SelectionRanges ranges) implements Msg {}

  /** Document {@code doc}'s text rested on {@code text}: ask, if nothing changed since. */
  record Due(int doc, Rope text) implements Msg {}

  /** The servers' answers about document {@code doc} as its text was {@code text}. */
  record Answered(int doc, Rope text, Result<Answer> answer) implements Msg {}

  /** Whether {@code msg} comes from work in the background, not from the user. */
  static boolean background(Msg msg) {
    return !(msg instanceof Expand);
  }

  // ---- update
  // --------------------------------------------------------------------------------------

  static State state(Pad.Model m) {
    return m.code().decor();
  }

  static Pad.Model with(Pad.Model m, State s) {
    return m.code(m.code().decor(s));
  }

  private static boolean hints(Prefs p) {
    return p.options().bool("inlay_hints.enabled");
  }

  private static boolean tokens(Prefs p) {
    return p.options().bool("semantic_tokens.enabled");
  }

  private static Set<Integer> open(Pad.Model m) {
    var out = new HashSet<Integer>();
    for (var t : m.docs()) {
      out.add(t.id());
    }
    return out;
  }

  /**
   * The document asked about: the editor's, when a server serves it (its folding ranges are always
   * wanted).
   */
  private static Optional<Pad.Doc> asked(Pad.Model m, Pad.Env env) {
    return m.doc().filter(d -> Code.served(d, env));
  }

  /**
   * After each message: carry the shown document's answers to its text, and when they are not for
   * it and nothing is asked for it, ask once the text rests.
   */
  static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next, Pad.Env env) {
    var m = next.state();
    var d = asked(m, env);
    if (d.isEmpty()) {
      return next;
    }
    var doc = d.get();
    var s = state(m);
    var before = s.of(doc.id()).orElse(null);
    var e = before == null ? Entry.empty(doc.text()) : before.moved(doc.text());
    if (e.fresh() || e.asking().filter(a -> a.equals(doc.text())).isPresent()) {
      return e == before ? next : Next.of(with(m, s.with(doc.id(), e, open(m))), next.cmd());
    }
    var asking = e.asking(Optional.of(doc.text()));
    return Next.of(
        with(m, s.with(doc.id(), asking, open(m))),
        next.cmd().combine(Cmd.after(REST, new Due(doc.id(), doc.text()))));
  }

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg, Pad.Env env) {
    var s = state(m);
    return switch (msg) {
      case Due(var doc, var text) -> {
        var d = asked(m, env).filter(x -> x.id() == doc && x.text().equals(text));
        var e = s.of(doc).orElse(null);
        if (d.isEmpty() || e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(m); // typed on since, or another file: its own rest asks
        }
        var file = d.get().path().orElseThrow();
        var port = env.languages();
        boolean withHints = hints(m.prefs());
        boolean withTokens = tokens(m.prefs());
        var whole = new Lsp.Span(new Lsp.Pos(0, 0), Lsp.posInLines(text, text.length()));
        yield Next.of(
            m,
            Cmd.perform(
                () ->
                    new Answer(
                        withHints ? port.inlayHints(file, whole) : List.of(),
                        withTokens ? port.semanticTokens(file) : List.of(),
                        port.foldingRanges(file)),
                r -> new Answered(doc, text, r)));
      }
      case Expand(var doc, var ask) -> {
        var file =
            m.docs().stream()
                .filter(t -> t.id() == doc && t instanceof Pad.Doc)
                .map(t -> (Pad.Doc) t)
                .filter(d -> Code.served(d, env))
                .findFirst()
                .flatMap(Pad.Tab::path);
        if (file.isEmpty()) {
          yield Next.of(with(m, s.grown(new Grown(doc, Trees.ranges(m, doc, ask)))));
        }
        var port = env.languages();
        var path = file.get();
        yield Next.of(
            m,
            Cmd.perform(
                () -> ranges(ask, port.selectionRanges(path, positions(ask))),
                r -> new Expanded(doc, r.fold(x -> x, err -> SelectionRanges.none(ask)))));
      }
      case Expanded(var doc, var ranges) -> Next.of(with(m, s.grown(new Grown(doc, ranges))));
      case Answered(var doc, var text, var answer) -> {
        var e = s.of(doc).orElse(null);
        if (e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(m);
        }
        var file = m.docs().stream().filter(t -> t.id() == doc).findFirst().flatMap(Pad.Tab::path);
        yield answer.fold(
            a -> {
              if (a.isEmpty()
                  && Symbols.starting(m, file)) { // the server is still loading: ask again
                return Next.<Pad.Model, Pad.Msg>of(m, Cmd.after(RETRY, new Due(doc, text)));
              }
              var now =
                  m.docs().stream()
                      .filter(t -> t.id() == doc && t instanceof Pad.Doc)
                      .map(t -> ((Pad.Doc) t).text())
                      .findFirst()
                      .orElse(text);
              return Next.<Pad.Model, Pad.Msg>of(
                  with(m, s.with(doc, placed(text, a).moved(now), open(m))));
            },
            err ->
                Next.of(
                    with(
                        m,
                        s.with(
                            doc,
                            new Entry(
                                e.text(), true, Optional.empty(), e.hints(), e.marks(), e.folds()),
                            open(m)))));
      }
    };
  }

  /** The places of {@code ask} as the server counts them. Pure. */
  static List<Lsp.Pos> positions(SelectionRanges.Ask ask) {
    var out = new ArrayList<Lsp.Pos>(ask.at().size());
    for (int at : ask.at()) {
      out.add(Lsp.posInLines(ask.text(), at));
    }
    return out;
  }

  /**
   * The server's {@code chains} as the answer to {@code ask}, in its text's indices: one chain a
   * place, empty where the server gave none. Pure.
   */
  static SelectionRanges ranges(SelectionRanges.Ask ask, List<List<Lsp.Span>> chains) {
    var out = new ArrayList<List<TextRange>>(ask.at().size());
    for (int i = 0; i < ask.at().size(); i++) {
      var chain = new ArrayList<TextRange>();
      if (i < chains.size()) {
        for (var span : chains.get(i)) {
          int from = Lsp.indexInLines(ask.text(), span.start());
          int to = Lsp.indexInLines(ask.text(), span.end());
          if (to >= from) {
            chain.add(new TextRange(from, to));
          }
        }
      }
      out.add(chain);
    }
    return new SelectionRanges(ask, out);
  }

  // ---- view
  // ----------------------------------------------------------------------------------------

  /** What an entry is drawn as, for one look; made once per entry and look ({@link #drawn}). */
  record Drawn(List<Inlay> inlays, Paints paints) {
    static final Drawn NONE = new Drawn(List.of(), Paints.NONE);
  }

  private record Memo(
      Entry entry, SyntaxTheme syntax, Color ink, String root, int flags, Drawn drawn) {}

  private static volatile Memo last;

  /**
   * What {@code e} is drawn as under {@code syntax}, hints in {@code ink}: the inlays of the hint
   * kinds the settings show and the paints of the scopes the theme colours. The last one is kept,
   * so the same entry and look give the same instances each frame.
   */
  static Drawn drawn(Entry e, SyntaxTheme syntax, Color ink, String root, Prefs p) {
    int flags =
        (hints(p) ? 1 : 0)
            | (tokens(p) ? 2 : 0)
            | (p.options().bool("inlay_hints.show_type_hints") ? 4 : 0)
            | (p.options().bool("inlay_hints.show_parameter_hints") ? 8 : 0)
            | (p.options().bool("inlay_hints.show_other_hints") ? 16 : 0);
    var memo = last;
    if (memo != null
        && memo.entry() == e
        && memo.flags() == flags
        && memo.root().equals(root)
        && memo.ink().equals(ink)
        && (memo.syntax() == syntax || memo.syntax().equals(syntax))) {
      return memo.drawn();
    }
    var drawn = new Drawn(inlays(e, ink, flags), paints(e, syntax, root, flags));
    last = new Memo(e, syntax, ink, root, flags, drawn);
    return drawn;
  }

  private static List<Inlay> inlays(Entry e, Color ink, int flags) {
    if ((flags & 1) == 0 || e.hints().isEmpty()) {
      return List.of();
    }
    var look = Style.empty().color(ink.withAlpha(0.6)).background(ink.withAlpha(0.07));
    var out = new ArrayList<Inlay>(e.hints().size());
    for (var h : e.hints()) {
      var hint = h.hint();
      int shown =
          switch (hint.kind()) {
            case TYPE -> 4;
            case PARAMETER -> 8;
            case OTHER -> 16;
          };
      if ((flags & shown) != 0 && !hint.label().isBlank()) {
        out.add(new Inlay(h.at(), hint.label().strip(), look, hint.padLeft(), hint.padRight()));
      }
    }
    return out;
  }

  private static Paints paints(Entry e, SyntaxTheme syntax, String root, int flags) {
    if ((flags & 2) == 0 || e.marks().isEmpty()) {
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
    return Paints.of(out);
  }

  /**
   * The editor with the shown document's inlay hints, the names its server classed painted, its
   * folding ranges, and Expand Selection asking here.
   */
  static Node.Editor<Pad.Msg> decorate(
      Node.Editor<Pad.Msg> editor, Pad.Model m, Pad.Doc d, SyntaxTheme syntax, Color ink) {
    int id = d.id();
    editor =
        editor
            .onSelectionRanges(ask -> new Expand(id, ask))
            .selectionRanges(state(m).grown().filter(g -> g.doc() == id).map(Grown::ranges));
    var e = state(m).of(d.id()).filter(x -> x.text() == d.text() || x.text().equals(d.text()));
    if (e.isEmpty()) {
      var tree = Trees.folds(m, d);
      return tree.isEmpty() ? editor : editor.foldRanges(tree);
    }
    var drawn = drawn(e.get(), syntax, ink, Languages.of(d.name()).scope(), m.prefs());
    var folds = e.get().folds().isEmpty() ? Trees.folds(m, d) : e.get().folds();
    return editor.inlays(drawn.inlays()).paints(drawn.paints()).foldRanges(folds);
  }
}
