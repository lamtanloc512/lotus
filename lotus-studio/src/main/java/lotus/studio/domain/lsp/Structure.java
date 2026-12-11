package lotus.studio.domain.lsp;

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
import lotus.studio.domain.syntax.Trees;

/**
 * What a language says of the shown text's structure (ADR 0120): the folding ranges its server
 * gives ({@code textDocument/foldingRange}), which the editor folds by instead of by indentation
 * ({@link FoldRanges}), the last answer to the editor's Expand Selection ({@code
 * textDocument/selectionRange}), and what Tree-sitter read of the documents ({@link Trees}, ADR
 * 0122). Value type.
 *
 * <p>The ranges follow the editor: once the shown text rests ({@link #REST}) and they are not for
 * it, the server is asked again; meanwhile the last ones are carried through each edit by the lines
 * it added ({@link FoldRanges#edited}). An answer for a text that is no longer the one asked about
 * is dropped. A server still loading that answers with nothing is asked again a little later
 * ({@link #RETRY}).
 *
 * @param docs each open document's folding ranges, by file
 * @param grown the last answer to an editor's Expand Selection, until the next
 * @param trees what Tree-sitter read of the documents
 */
public record Structure(Map<Path, Structure.Entry> docs, Optional<Grown> grown, Trees trees) {

  /** How long the text must rest before it is asked about. */
  public static final Duration REST = Duration.ofMillis(300);

  /**
   * How long to wait before asking again a server that is still loading and answered with nothing.
   */
  public static final Duration RETRY = Duration.ofSeconds(2);

  /** Nothing asked or read yet. */
  public static final Structure NONE = new Structure(Map.of(), Optional.empty(), Trees.NONE);

  public Structure {
    docs = Map.copyOf(docs);
    Objects.requireNonNull(grown, "grown");
    Objects.requireNonNull(trees, "trees");
  }

  /**
   * One document's folding ranges.
   *
   * @param text the text {@code folds} are of
   * @param fresh whether they were given for {@code text} (else they were carried through edits)
   * @param asking the text a question is waiting for, if one is
   * @param folds the folding ranges, by line
   */
  public record Entry(Rope text, boolean fresh, Optional<Rope> asking, FoldRanges folds) {
    public Entry {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(asking, "asking");
      Objects.requireNonNull(folds, "folds");
    }

    /** Nothing known of {@code text}. */
    public static Entry empty(Rope text) {
      return new Entry(text, false, Optional.empty(), FoldRanges.NONE);
    }

    public Entry asking(Optional<Rope> a) {
      return new Entry(text, fresh, a, folds);
    }

    /**
     * The ranges carried to {@code after}, an edit of {@code text}: they move by the lines the edit
     * added ({@link FoldRanges#edited}). Not fresh unless the text is the same instance. Law ({@code
     * StructureLawsTest}): a folding range wholly before or after the edit heads and ends on the
     * same lines of text as before.
     */
    public Entry moved(Rope after) {
      if (after == text) {
        return this;
      }
      if (after.equals(text)) {
        return new Entry(after, fresh, asking, folds);
      }
      return new Entry(after, false, asking, folds.edited(text, after));
    }
  }

  /**
   * The answer to an editor's Expand Selection.
   *
   * @param file the document it is about
   * @param ranges the answer
   */
  public record Grown(Path file, SelectionRanges ranges) {
    public Grown {
      Objects.requireNonNull(file, "file");
      Objects.requireNonNull(ranges, "ranges");
    }
  }

  /** The entry of {@code file}, if one is kept. */
  public Optional<Entry> of(Path file) {
    return Optional.ofNullable(docs.get(file));
  }

  /** With {@code file}'s entry; documents no longer open ({@code open}) are dropped. */
  public Structure with(Path file, Entry e, Set<Path> open) {
    var next = new HashMap<Path, Entry>();
    for (var x : docs.entrySet()) {
      if (open.contains(x.getKey())) {
        next.put(x.getKey(), x.getValue());
      }
    }
    next.put(file, e);
    return new Structure(next, grown.filter(g -> open.contains(g.file())), trees);
  }

  public Structure grown(Grown g) {
    return new Structure(docs, Optional.of(g), trees);
  }

  public Structure trees(Trees t) {
    return new Structure(docs, grown, t);
  }

  /** The answer for {@code text}: its folding ranges, fresh, asking nothing. Pure. */
  public static Entry placed(Rope text, List<Lsp.Folding> folds) {
    return new Entry(text, true, Optional.empty(), folds(text, folds));
  }

  /** {@code folds} as ranges of {@code text}'s lines: those past its last line cut to it. Pure. */
  public static FoldRanges folds(Rope text, List<Lsp.Folding> folds) {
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

  /** The places of {@code ask} as the server counts them. Pure. */
  public static List<Lsp.Pos> positions(SelectionRanges.Ask ask) {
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
  public static SelectionRanges ranges(SelectionRanges.Ask ask, List<List<Lsp.Span>> chains) {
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
}
