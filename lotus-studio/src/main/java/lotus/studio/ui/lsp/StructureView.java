package lotus.studio.ui.lsp;

import java.util.function.UnaryOperator;
import lotus.api.FoldRanges;
import lotus.api.Node;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.Structure;
import lotus.studio.domain.lsp.StructureMessage;
import lotus.studio.domain.syntax.Trees;

/**
 * What a language says of a file's structure, on its editor (ADR 0120, ADR 0122): the folding
 * ranges its server gave for the shown text, else those of its Tree-sitter tree, else none (the
 * editor folds by indentation), and Expand Selection asking here and getting its answer. Pure
 * view.
 */
public final class StructureView {

  private StructureView() {}

  /**
   * {@code editor} of {@code d} with its folding ranges and Expand Selection's question and answer;
   * what it sends goes through {@code via}.
   */
  public static Node.Editor<Message> decorate(
      Node.Editor<Message> editor, Studio s, Tab.Doc d, UnaryOperator<Message> via) {
    var file = d.file();
    var st = s.lsp().structure();
    editor =
        editor
            .onSelectionRanges(ask -> via.apply(new StructureMessage.Expand(file, ask)))
            .selectionRanges(
                st.grown().filter(g -> g.file().equals(file)).map(Structure.Grown::ranges));
    var tree =
        Trees.grammar(s.inUse().options(), d.language()).isPresent()
            ? st.trees().folds(file, d.text())
            : FoldRanges.NONE;
    var e = st.of(file).filter(x -> x.text() == d.text() || x.text().equals(d.text()));
    if (e.isEmpty()) {
      return tree.isEmpty() ? editor : editor.foldRanges(tree);
    }
    return editor.foldRanges(e.get().folds().isEmpty() ? tree : e.get().folds());
  }
}
