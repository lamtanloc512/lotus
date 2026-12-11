package lotus.pad;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lotus.api.Cmd;
import lotus.api.FoldRanges;
import lotus.api.Highlighter;
import lotus.api.Next;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.Style;
import lotus.api.TextRange;
import lotus.kit.SyntaxTheme;
import lotus.pad.syntax.Languages;
import lotus.syntax.Grammar;
import lotus.syntax.SyntaxTree;
import lotus.syntax.TreeColours;
import lotus.syntax.TreeSitter;

/**
 * The shown document read by Tree-sitter (ADR 0122), behind the {@code tree_sitter} setting, off by
 * default: its colours by window, its folds when no server gives any, and Expand Selection's ranges
 * when no server serves the file.
 *
 * <p>After each message, a document whose language has a grammar and whose tree is not of its text
 * is read again from its last tree, one read at a time per document, in a command; the frames in
 * between carry the last tree's colours through the edit ({@link Highlighter.Parsed}). Once the
 * text rests ({@link Decor#REST}), a tree with an error is read whole and the folds are worked out,
 * in a command too; meanwhile the last folds move with the edits ({@link FoldRanges#edited}). With
 * no Tree-sitter libraries, or a grammar missing, the first read says so and the lexers stay.
 *
 * <p>State and update are pure: the libraries are looked for, and every tree is read, in commands.
 */
final class Trees {

  private Trees() {}

  /** The setting that turns it on. */
  static final String SETTING = "tree_sitter";

  /** The languages read with a grammar, by the name Lotuspad's language table gives them. */
  static final Map<String, Grammar> GRAMMARS = Map.of(Grammar.JAVA.name(), Grammar.JAVA);

  /**
   * One document's tree.
   *
   * @param tree the last tree read, if one was
   * @param asking the text a read is under way for, if one is
   * @param folds where the text folds, worked out when it last rested and moved with edits since
   * @param foldsOf the text {@code folds} are of
   */
  record Entry(
      Optional<SyntaxTree> tree, Optional<Rope> asking, FoldRanges folds, Optional<Rope> foldsOf) {
    Entry {
      Objects.requireNonNull(tree, "tree");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(folds, "folds");
      Objects.requireNonNull(foldsOf, "foldsOf");
    }

    static final Entry NONE =
        new Entry(Optional.empty(), Optional.empty(), FoldRanges.NONE, Optional.empty());

    Entry tree(SyntaxTree t) {
      return new Entry(Optional.of(t), Optional.empty(), folds, foldsOf);
    }

    Entry asking(Rope text) {
      return new Entry(tree, Optional.of(text), folds, foldsOf);
    }

    Entry folds(FoldRanges f, Rope of) {
      return new Entry(tree, asking, f, Optional.of(of));
    }

    /** The folds moved to {@code text} by the edit since they were worked out. */
    Entry movedTo(Rope text) {
      if (foldsOf.isEmpty() || foldsOf.get() == text) {
        return this;
      }
      return new Entry(tree, asking, folds.edited(foldsOf.get(), text), Optional.of(text));
    }
  }

  /**
   * Each open document's tree, by its id.
   *
   * @param docs the entries
   * @param missing the libraries or a grammar were looked for and are not there: nothing is read
   */
  record State(Map<Integer, Entry> docs, boolean missing) {
    State {
      docs = Map.copyOf(docs);
    }

    static final State EMPTY = new State(Map.of(), false);

    Entry of(int doc) {
      return docs.getOrDefault(doc, Entry.NONE);
    }

    /** With document {@code doc}'s entry; documents no longer open ({@code open}) are dropped. */
    State with(int doc, Entry e, Set<Integer> open) {
      var next = new HashMap<Integer, Entry>();
      for (var x : docs.entrySet()) {
        if (open.contains(x.getKey())) {
          next.put(x.getKey(), x.getValue());
        }
      }
      next.put(doc, e);
      return new State(next, missing);
    }
  }

  /** Messages of the trees. */
  sealed interface Msg extends Pad.Msg permits Read, Rested, Settled {}

  /** Document {@code doc}'s text {@code text} read: the tree, or empty when it cannot be. */
  record Read(int doc, Rope text, Result<Optional<SyntaxTree>> tree) implements Msg {}

  /** Document {@code doc}'s text rested on {@code text}. */
  record Rested(int doc, Rope text) implements Msg {}

  /** Document {@code doc}'s tree settled, and its folds. */
  record Settled(int doc, SyntaxTree tree, FoldRanges folds) implements Msg {}

  static State state(Pad.Model m) {
    return Decor.state(m).trees();
  }

  static Pad.Model with(Pad.Model m, State s) {
    return Decor.with(m, Decor.state(m).trees(s));
  }

  private static Set<Integer> open(Pad.Model m) {
    var out = new HashSet<Integer>();
    for (var t : m.docs()) {
      out.add(t.id());
    }
    return out;
  }

  /** The grammar {@code d} is read with, when the setting is on and its language has one. */
  static Optional<Grammar> grammar(Pad.Model m, Pad.Doc d) {
    if (!m.prefs().options().bool(SETTING)) {
      return Optional.empty();
    }
    return Optional.ofNullable(GRAMMARS.get(Languages.of(d.name()).name()));
  }

  /**
   * After each message: when the shown document's tree is not of its text and no read is under way,
   * read it, and say when the text rests.
   */
  static Next<Pad.Model, Pad.Msg> follow(Next<Pad.Model, Pad.Msg> next) {
    var m = next.state();
    var s = state(m);
    if (s.missing()) {
      return next;
    }
    var d = m.doc().orElse(null);
    var g = d == null ? Optional.<Grammar>empty() : grammar(m, d);
    if (g.isEmpty()) {
      return next;
    }
    var text = d.text();
    var before = s.of(d.id());
    var e = before.movedTo(text);
    boolean fresh = e.tree().filter(t -> t.text() == text).isPresent();
    if (fresh || e.asking().isPresent()) {
      return e == before ? next : Next.of(with(m, s.with(d.id(), e, open(m))), next.cmd());
    }
    var last = e.tree();
    var grammar = g.get();
    int id = d.id();
    return Next.of(
        with(m, s.with(id, e.asking(text), open(m))),
        next.cmd()
            .combine(
                Cmd.perform(
                    () ->
                        last.isPresent() && last.get().grammar().equals(grammar)
                            ? Optional.of(last.get().next(text))
                            : TreeSitter.configured()
                                .flatMap(TreeSitter::at)
                                .flatMap(t -> t.reader(grammar))
                                .map(r -> r.read(text)),
                    r -> new Read(id, text, r)))
            .combine(Cmd.after(REST, new Rested(id, text))));
  }

  /** How long the text must rest before a tree with an error is read whole and folds worked out. */
  static final Duration REST = Decor.REST;

  static Next<Pad.Model, Pad.Msg> update(Pad.Model m, Msg msg) {
    var s = state(m);
    return switch (msg) {
      case Read(var doc, var text, var tree) -> {
        var e = s.of(doc);
        if (!tree.isOk()) {
          var kept = new Entry(e.tree(), Optional.empty(), e.folds(), e.foldsOf());
          yield Next.of(with(m, s.with(doc, kept, open(m))));
        }
        var found = tree.fold(t -> t, err -> Optional.<SyntaxTree>empty());
        if (found.isEmpty()) {
          yield Next.of(with(m, new State(Map.of(), true)));
        }
        yield Next.of(with(m, s.with(doc, e.tree(found.get()), open(m))));
      }
      case Rested(var doc, var text) -> {
        var t = s.of(doc).tree().filter(x -> x.text() == text).filter(x -> current(m, doc, text));
        if (t.isEmpty()) {
          yield Next.of(m);
        }
        var tree = t.get();
        yield Next.of(
            m,
            Cmd.perform(
                () -> {
                  var settled = tree.settled();
                  return new Settled(doc, settled, settled.folds());
                },
                r -> r.fold(x -> x, err -> new Settled(doc, tree, FoldRanges.NONE))));
      }
      case Settled(var doc, var tree, var folds) -> {
        if (!current(m, doc, tree.text())) {
          yield Next.of(m);
        }
        var e = s.of(doc);
        yield Next.of(with(m, s.with(doc, e.tree(tree).folds(folds, tree.text()), open(m))));
      }
    };
  }

  private static boolean current(Pad.Model m, int doc, Rope text) {
    return m.texts().stream().anyMatch(d -> d.id() == doc && d.text() == text);
  }

  // ---- what the editor shows
  // ---------------------------------------------------------------------

  /**
   * {@code d}'s colours from its tree, over {@code lexer}, in {@code syntax}: the same instance for
   * the same tree and theme, so the editor keeps a window's colours from frame to frame.
   */
  static Optional<Highlighter> colours(
      Pad.Model m, Pad.Doc d, Highlighter lexer, SyntaxTheme syntax) {
    if (grammar(m, d).isEmpty()) {
      return Optional.empty();
    }
    var tree = state(m).of(d.id()).tree();
    if (tree.isEmpty()) {
      return Optional.empty();
    }
    var key = new ColoursKey(tree.get(), syntax, lexer);
    synchronized (COLOURS) {
      return Optional.of(
          COLOURS.computeIfAbsent(
              key, k -> new TreeColours(k.tree(), styles(syntax, k.tree().grammar()), lexer)));
    }
  }

  /** What a {@link TreeColours} is made of; a tree compares by identity. */
  private record ColoursKey(SyntaxTree tree, SyntaxTheme syntax, Highlighter lexer) {}

  /** The colours made last, one per shown tree and theme; a few, so split panes keep theirs. */
  private static final Map<ColoursKey, TreeColours> COLOURS =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<ColoursKey, TreeColours> eldest) {
          return size() > 8;
        }
      };

  private static final Map<List<Object>, Function<String, Style>> STYLES =
      new ConcurrentHashMap<>();

  /**
   * A scope's style in {@code syntax}, as the lexers' palette asks for it ({@code
   * keyword.control.java} inside {@code source.java}); memoised per theme and grammar.
   */
  static Function<String, Style> styles(SyntaxTheme syntax, Grammar g) {
    return STYLES.computeIfAbsent(
        List.of(syntax, g),
        k -> {
          var root = g.scope();
          var suffix = "." + root.substring(root.lastIndexOf('.') + 1);
          var made = new ConcurrentHashMap<String, Style>();
          return scope -> made.computeIfAbsent(scope, x -> syntax.style(root, x + suffix));
        });
  }

  /** The folds of {@code d} from its tree, when it has some for its text. */
  static FoldRanges folds(Pad.Model m, Pad.Doc d) {
    if (grammar(m, d).isEmpty()) {
      return FoldRanges.NONE;
    }
    var e = state(m).of(d.id());
    return e.foldsOf().filter(t -> t == d.text()).isPresent() ? e.folds() : FoldRanges.NONE;
  }

  /**
   * The answer to Expand Selection's {@code ask} from document {@code doc}'s tree, when it is of
   * the asked text; else none, and the editor grows by its own rules.
   */
  static SelectionRanges ranges(Pad.Model m, int doc, SelectionRanges.Ask ask) {
    var tree =
        m.texts().stream()
            .filter(d -> d.id() == doc && grammar(m, d).isPresent())
            .findFirst()
            .flatMap(d -> state(m).of(doc).tree())
            .filter(t -> t.text() == ask.text() || t.text().equals(ask.text()));
    if (tree.isEmpty()) {
      return SelectionRanges.none(ask);
    }
    var chains = new ArrayList<List<TextRange>>(ask.at().size());
    for (int at : ask.at()) {
      chains.add(tree.get().around(at));
    }
    return new SelectionRanges(ask, chains);
  }
}
