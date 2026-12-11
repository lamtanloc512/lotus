package lotus.studio.domain.syntax;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lotus.api.FoldRanges;
import lotus.api.Rope;
import lotus.api.SelectionRanges;
import lotus.api.TextRange;
import lotus.studio.domain.settings.Options;
import lotus.syntax.Grammar;
import lotus.syntax.SyntaxTree;

/**
 * What Tree-sitter read of the open documents (ADR 0122), behind the {@code tree_sitter} setting,
 * off by default: each document's last tree, the read under way, and its folds once the text
 * rested. Value type.
 *
 * <p>After each message, a document whose language has a grammar and whose tree is not of its text
 * is read again from its last tree, one read at a time per document; the frames in between carry
 * the last tree's colours through the edit. Once the text rests ({@link #REST}), a tree with an
 * error is read whole and the folds are worked out; meanwhile the last folds move with the edits
 * ({@link FoldRanges#edited}). With no Tree-sitter libraries, or a grammar missing, the first read
 * says so ({@code missing}) and the lexers stay.
 *
 * @param docs each document's entry, by file
 * @param missing the libraries or a grammar were looked for and are not there: nothing is read
 */
public record Trees(Map<Path, Trees.Entry> docs, boolean missing) {

  /** The setting that turns it on. */
  public static final String SETTING = "tree_sitter";

  /** The languages read with a grammar, by the name the language table gives them. */
  public static final Map<String, Grammar> GRAMMARS = Map.of(Grammar.JAVA.name(), Grammar.JAVA);

  /** How long the text must rest before a tree with an error is read whole and folds worked out. */
  public static final Duration REST = Duration.ofMillis(300);

  /** Nothing read. */
  public static final Trees NONE = new Trees(Map.of(), false);

  public Trees {
    docs = Map.copyOf(docs);
  }

  /**
   * One document's tree.
   *
   * @param tree the last tree read, if one was
   * @param asking the text a read is under way for, if one is
   * @param folds where the text folds, worked out when it last rested and moved with edits since
   * @param foldsOf the text {@code folds} are of
   */
  public record Entry(
      Optional<SyntaxTree> tree, Optional<Rope> asking, FoldRanges folds, Optional<Rope> foldsOf) {
    public Entry {
      Objects.requireNonNull(tree, "tree");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(folds, "folds");
      Objects.requireNonNull(foldsOf, "foldsOf");
    }

    public static final Entry NONE =
        new Entry(Optional.empty(), Optional.empty(), FoldRanges.NONE, Optional.empty());

    public Entry tree(SyntaxTree t) {
      return new Entry(Optional.of(t), Optional.empty(), folds, foldsOf);
    }

    public Entry asking(Rope text) {
      return new Entry(tree, Optional.of(text), folds, foldsOf);
    }

    /** The read under way given up: the last tree and folds kept. */
    public Entry unasked() {
      return new Entry(tree, Optional.empty(), folds, foldsOf);
    }

    public Entry folds(FoldRanges f, Rope of) {
      return new Entry(tree, asking, f, Optional.of(of));
    }

    /** The folds moved to {@code text} by the edit since they were worked out. */
    public Entry movedTo(Rope text) {
      if (foldsOf.isEmpty() || foldsOf.get() == text) {
        return this;
      }
      return new Entry(tree, asking, folds.edited(foldsOf.get(), text), Optional.of(text));
    }
  }

  /**
   * A tree read whole again once its text rested, and its folds.
   *
   * @param tree the tree
   * @param folds where its text folds
   */
  public record Settled(SyntaxTree tree, FoldRanges folds) {
    public Settled {
      Objects.requireNonNull(tree, "tree");
      Objects.requireNonNull(folds, "folds");
    }
  }

  public Entry of(Path file) {
    return docs.getOrDefault(file, Entry.NONE);
  }

  /** With {@code file}'s entry; documents no longer open ({@code open}) are dropped. */
  public Trees with(Path file, Entry e, Set<Path> open) {
    var next = new HashMap<Path, Entry>();
    for (var x : docs.entrySet()) {
      if (open.contains(x.getKey())) {
        next.put(x.getKey(), x.getValue());
      }
    }
    next.put(file, e);
    return new Trees(next, missing);
  }

  /** The grammar {@code language} is read with, when {@code options} turn it on and it has one. */
  public static Optional<Grammar> grammar(Options options, Languages.Language language) {
    if (!options.bool(SETTING)) {
      return Optional.empty();
    }
    return Optional.ofNullable(GRAMMARS.get(language.name()));
  }

  /** The folds of {@code file} from its tree, when it has some for {@code text}. */
  public FoldRanges folds(Path file, Rope text) {
    var e = of(file);
    return e.foldsOf().filter(t -> t == text).isPresent() ? e.folds() : FoldRanges.NONE;
  }

  /**
   * The answer to Expand Selection's {@code ask} from {@code file}'s tree, when it is of the asked
   * text; else none, and the editor grows by its own rules.
   */
  public SelectionRanges ranges(Path file, SelectionRanges.Ask ask) {
    var tree =
        of(file).tree().filter(t -> t.text() == ask.text() || t.text().equals(ask.text()));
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
