package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lotus.api.Anchor;
import lotus.api.Rope;
import lotus.api.Syntax;
import lotus.api.TextRange;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;

/**
 * The language features' pure rules in the editor: the problems where the caret or the pointer is,
 * the completion list (filtered by what is typed, moved through, accepted), and the hover card's
 * life (asked, answered, kept while the pointer is on the word or the card, closed after a grace).
 *
 * <p>Laws ({@code CodeRulesLawsTest}): accepting a completion leaves the text before the word and
 * after the caret as they were; moving through the list keeps the row among those shown; a hover
 * answer for a word the pointer left changes nothing.
 */
public final class CodeRules {

  private CodeRules() {}

  /** How long typing rests in the project's symbol picker before the servers are asked. */
  public static final Duration SYMBOLS_REST = Duration.ofMillis(200);

  /** How many completions the list shows at once. */
  public static final int SHOWN = 10;

  /** How long the pointer may be off both the word and its hover card before the card closes. */
  public static final Duration HOVER_GRACE = Duration.ofMillis(300);

  /** The server state of {@code language} (the editor's name, {@code "Java"}), if one said any. */
  public static Optional<Map.Entry<String, String>> serverFor(LspState s, String language) {
    var name = language.toLowerCase(Locale.ROOT);
    return s.status().entrySet().stream()
        .filter(e -> e.getKey().equalsIgnoreCase(name) || name.startsWith(e.getKey()))
        .findFirst();
  }

  /** Whether a server serves {@code d}: it runs, or is loading its project. */
  public static boolean served(LspState s, Tab.Doc d) {
    return serverFor(s, d.language().name())
        .map(e -> Lsp.Status.stateOf(e.getValue()))
        .filter(x -> x == Lsp.ServerState.READY || x == Lsp.ServerState.LOADING)
        .isPresent();
  }

  /** Whether the server of {@code d} is still loading its project, so it may answer nothing yet. */
  public static boolean loading(LspState s, Tab.Doc d) {
    return serverFor(s, d.language().name())
        .map(e -> Lsp.Status.stateOf(e.getValue()))
        .filter(x -> x == Lsp.ServerState.LOADING)
        .isPresent();
  }

  /**
   * The most serious problem on the caret's line (the first of them in the line), as the status bar
   * tells it beside the counts.
   */
  public static Optional<Lsp.Diagnostic> atCaret(LspState s, Tab.Doc d) {
    var list = s.problems().get(d.file());
    if (list == null) {
      return Optional.empty();
    }
    int line = d.caret().line() - 1;
    return list.stream()
        .filter(p -> p.severity() != Lsp.Severity.HINT)
        .filter(p -> p.span().start().line() <= line && line <= p.span().end().line())
        .min(Comparator.comparing(Lsp.Diagnostic::severity));
  }

  /** The problems of {@code file} whose span holds {@code index} of {@code text}. */
  public static List<Lsp.Diagnostic> problemsAt(LspState s, Path file, Rope text, int index) {
    var out = new ArrayList<Lsp.Diagnostic>();
    for (var p : s.of(file)) {
      int from = Lsp.index(text, p.span().start());
      int to = Math.max(from + 1, Lsp.index(text, p.span().end()));
      if (index >= from && index <= to) {
        out.add(p);
      }
    }
    return out;
  }

  /** The word at {@code index} and the problems there, as the text indices a hover is for. */
  public static TextRange overAt(CharSequence text, int index, List<Lsp.Diagnostic> problems) {
    int at = Math.clamp(index, 0, text.length());
    int from = Lsp.wordStart(text, at);
    int to = at;
    while (to < text.length() && Lsp.isWord(text.charAt(to))) {
      to++;
    }
    for (var p : problems) {
      int start = Lsp.index(text, p.span().start());
      from = Math.min(from, start);
      to = Math.max(to, Math.max(start + 1, Lsp.index(text, p.span().end())));
    }
    return new TextRange(from, to);
  }

  /** Whether {@code index} of {@code text} is on a word, which a server may know of. */
  public static boolean onWord(CharSequence text, int index) {
    return index >= 0 && index < text.length() && Lsp.isWord(text.charAt(index));
  }

  /** The hover card shown, if one is. */
  public static Optional<Popup.Hover> hover(LspState s) {
    return s.popup().filter(p -> p instanceof Popup.Hover).map(p -> (Popup.Hover) p);
  }

  /** The completion list shown, if one is. */
  public static Optional<Popup.Completions> completions(LspState s) {
    return s.popup().filter(p -> p instanceof Popup.Completions).map(p -> (Popup.Completions) p);
  }

  /** What was typed of the word a list completes: the text from its start to the caret. */
  public static String typed(Popup.Completions list, Tab.Doc d) {
    int caret = Math.clamp(d.caret().index(), 0, d.text().length());
    int from = Math.min(list.from(), caret);
    return d.text().slice(from, caret).toString();
  }

  /** The rows {@code list} shows over {@code d}. */
  public static List<Lsp.Completion> shown(Popup.Completions list, Tab.Doc d) {
    return list.shown(typed(list, d));
  }

  /**
   * The list the server gave for {@code d} at {@code from}, hanging from {@code at}: none when it
   * gave nothing that matches what is typed.
   */
  public static Optional<Popup> completed(
      Tab.Doc d, int from, List<Lsp.Completion> items, Anchor at) {
    var list = new Popup.Completions(d.file(), from, items, 0, at);
    return shown(list, d).isEmpty() ? Optional.empty() : Optional.of(list);
  }

  /** {@code list} with its chosen row moved by {@code delta}, round the rows shown. */
  public static Popup.Completions move(Popup.Completions list, Tab.Doc d, int delta) {
    int n = Math.min(SHOWN, shown(list, d).size());
    return list.selected(n == 0 ? 0 : Math.floorMod(list.selected() + delta, n));
  }

  /** The row chosen in {@code list} over {@code d}, if it shows one. */
  public static Optional<Lsp.Completion> chosen(Popup.Completions list, Tab.Doc d) {
    var rows = shown(list, d);
    return list.selected() < rows.size()
        ? Optional.of(rows.get(list.selected()))
        : Optional.empty();
  }

  /** {@code list} with the item numbered {@code ref} filled in as {@code item}. */
  public static Popup.Completions resolved(Popup.Completions list, long ref, Lsp.Completion item) {
    var out = new ArrayList<Lsp.Completion>(list.all().size());
    for (var c : list.all()) {
      out.add(c.ref() == ref ? Lsp.resolved(c, item) : c);
    }
    return new Popup.Completions(list.file(), list.from(), out, list.selected(), list.at());
  }

  /** The text and caret after accepting row {@code i} of {@code list} in {@code d}, if it shows. */
  public static Optional<Lsp.Accepted> accept(Popup.Completions list, Tab.Doc d, int i) {
    var rows = shown(list, d);
    if (i < 0 || i >= rows.size()) {
      return Optional.empty();
    }
    return Optional.of(
        Lsp.accept(d.text().toString(), list.from(), d.caret().index(), rows.get(i)));
  }

  /**
   * Whether the list still fits the caret: it stays on the line and after the word's start, and
   * only word characters lie between them.
   */
  public static boolean fits(Popup.Completions list, Tab.Doc d) {
    int caret = d.caret().index();
    if (caret < list.from() || caret > d.text().length()) {
      return false;
    }
    for (int i = list.from(); i < caret; i++) {
      if (!Lsp.isWord(d.text().charAt(i))) {
        return false;
      }
    }
    return true;
  }

  /**
   * Whether {@code now} is {@code was} with one character typed: one character longer, or two
   * longer when the two are an opener and the closer typing added with it, or a quote and its twin.
   */
  public static boolean typedOne(Rope was, Rope now, Syntax pairs) {
    if (now.length() == was.length() + 1) {
      return true;
    }
    if (now.length() != was.length() + 2) {
      return false;
    }
    int common = was.commonPrefix(now);
    for (int at = Math.max(0, common - 1); at <= common; at++) {
      if (at + 1 >= now.length()) {
        continue;
      }
      char c = now.charAt(at);
      if ((pairs.isOpener(c) || pairs.isQuote(c))
          && now.charAt(at + 1) == pairs.closerOf(c)
          && now.slice(0, at).concat(now.slice(at + 2, now.length())).equals(was)) {
        return true;
      }
    }
    return false;
  }

  /**
   * The hover after the server's answer {@code said} for {@code over} of {@code file}: the card
   * filled in if it still waits for that word, else as it was; none when there is nothing to show.
   */
  public static LspState hoverShown(
      LspState s, Path file, TextRange over, int index, Optional<String> said) {
    var h = hover(s).filter(x -> !x.ready() && x.file().equals(file) && x.over().equals(over));
    if (h.isEmpty() || !h.get().covers(file, index)) {
      return s;
    }
    var answered = h.get().withAnswer(said.map(String::strip).orElse(""));
    return s.popup(
        !answered.visible() && !answered.name() ? Optional.empty() : Optional.of(answered));
  }

  /**
   * The span of the problem of {@code d} that comes next after its caret ({@code forward}), or
   * before it, round the file; none when the file has none.
   */
  public static Optional<TextRange> nextProblem(LspState s, Tab.Doc d, boolean forward) {
    var spans = new ArrayList<TextRange>();
    for (var p : s.of(d.file())) {
      int from = Lsp.index(d.text(), p.span().start());
      int to = Math.max(from, Lsp.index(d.text(), p.span().end()));
      spans.add(new TextRange(from, to));
    }
    if (spans.isEmpty()) {
      return Optional.empty();
    }
    spans.sort(Comparator.comparingInt(TextRange::start).thenComparingInt(TextRange::end));
    int caret = d.caret().index();
    if (forward) {
      return spans.stream()
          .filter(r -> r.start() > caret)
          .findFirst()
          .or(() -> Optional.of(spans.getFirst()));
    }
    return spans.reversed().stream()
        .filter(r -> r.start() < caret)
        .findFirst()
        .or(() -> Optional.of(spans.getLast()));
  }

  /** How many places Go Back remembers. */
  public static final int HISTORY = 50;

  /** Where the caret of {@code d} is, as a place to come back to. */
  public static Lsp.Location here(Tab.Doc d) {
    int caret = Math.clamp(d.caret().index(), 0, d.text().length());
    var pos = Lsp.pos(d.text(), caret);
    return new Lsp.Location(d.file(), new Lsp.Span(pos, pos));
  }

  /**
   * {@code s} after a jump from {@code from}: it is remembered last for Go Back (the oldest
   * forgotten past {@link #HISTORY}), and nothing is left to go forward to.
   */
  public static LspState jumped(LspState s, Optional<Lsp.Location> from) {
    var back = new ArrayList<>(s.back());
    from.ifPresent(back::add);
    while (back.size() > HISTORY) {
      back.removeFirst();
    }
    return s.history(back, List.of());
  }

  /**
   * {@code s} going back ({@code forward} false) or forward from {@code here}, and the place to go
   * to; none when there is nowhere to go.
   */
  public static Optional<Map.Entry<LspState, Lsp.Location>> step(
      LspState s, Lsp.Location here, boolean forward) {
    var from = new ArrayList<>(forward ? s.forward() : s.back());
    if (from.isEmpty()) {
      return Optional.empty();
    }
    var to = from.removeLast();
    var other = new ArrayList<>(forward ? s.back() : s.forward());
    other.add(here);
    var next = forward ? s.history(other, from) : s.history(from, other);
    return Optional.of(Map.entry(next, to));
  }

  /** The text range of {@code place} in {@code text}. */
  public static TextRange range(CharSequence text, Lsp.Span span) {
    int from = Lsp.index(text, span.start());
    int to = Math.max(from, Lsp.index(text, span.end()));
    return new TextRange(from, to);
  }

  /** How long the caret rests before the other uses of its symbol are asked for. */
  public static final Duration HIGHLIGHT_REST = Duration.ofMillis(150);

  /**
   * The lines a selection from {@code start} to {@code end} touches, as a span in the servers'
   * terms: from the start of the first to the end of the last; a selection that ends at the start
   * of a line leaves that line out.
   */
  public static Lsp.Span touchedLines(Rope text, int start, int end) {
    int a = Math.clamp(Math.min(start, end), 0, text.length());
    int b = Math.clamp(Math.max(start, end), 0, text.length());
    if (b > a && text.charAt(b - 1) == '\n') {
      b--;
    }
    int from = text.lineStart(text.lineOf(a));
    int to = text.lineEnd(text.lineOf(b));
    return new Lsp.Span(Lsp.pos(text, from), Lsp.pos(text, to));
  }

  /** The signature card shown, if one is. */
  public static Optional<Popup.Signature> signature(LspState s) {
    return s.popup().filter(p -> p instanceof Popup.Signature).map(p -> (Popup.Signature) p);
  }

  /** The marks of the other uses of the symbol at the caret of {@code d}; none for another text. */
  public static List<TextRange> highlightMarks(LspState s, Tab.Doc d) {
    return s.highlights()
        .filter(h -> h.file().equals(d.file()) && h.text() == d.text())
        .map(LspState.Highlights::ranges)
        .orElse(List.of());
  }

  /** The choice of places shown at the caret, if one is. */
  public static Optional<Popup.Choose> choice(LspState s) {
    return s.popup().filter(p -> p instanceof Popup.Choose).map(p -> (Popup.Choose) p);
  }

  /**
   * An edit across files applied: the window with the open text files changed in memory, the edits
   * of the files no tab holds, to make on disk, and where the shown file's caret goes.
   *
   * @param studio the window after it
   * @param disk the edits of the files no text tab holds
   * @param caret the shown file's caret, moved by the edits before it, if they changed that file
   */
  public record Applied(
      Studio studio, Map<Path, List<Lsp.Edit>> disk, Optional<Map.Entry<Path, Integer>> caret) {
    public Applied {
      disk = Map.copyOf(disk);
    }
  }

  /**
   * {@code edit} applied to {@code s}: each open text file's edits made to its text (undoable, as
   * typing is), the others' kept for the disk. Law: an open file's text is {@link Lsp#apply} of its
   * edits.
   */
  public static Applied apply(Studio s, Lsp.WorkspaceEdit edit) {
    var editors = s.editors();
    var disk = new TreeMap<Path, List<Lsp.Edit>>();
    Optional<Map.Entry<Path, Integer>> caret = Optional.empty();
    var shown = editors.shown();
    for (var e : edit.files().entrySet()) {
      var file = e.getKey();
      if (editors.tab(file).orElse(null) instanceof Tab.Doc d) {
        var text = d.text().toString();
        editors = EditorRules.edited(editors, file, Rope.of(Lsp.apply(text, e.getValue())));
        if (shown.equals(Optional.of(file))) {
          caret = Optional.of(Map.entry(file, Lsp.mapIndex(text, e.getValue(), d.caret().index())));
        }
      } else {
        disk.put(file, e.getValue());
      }
    }
    return new Applied(s.editors(editors), disk, caret);
  }

  /** The list of actions shown, if one is. */
  public static Optional<Popup.Actions> actions(LspState s) {
    return s.popup().filter(p -> p instanceof Popup.Actions).map(p -> (Popup.Actions) p);
  }
}
