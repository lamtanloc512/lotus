package lotus.studio.application.syntax;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.FoldRanges;
import lotus.api.Next;
import lotus.api.Rope;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.syntax.Trees;
import lotus.studio.domain.syntax.TreesMessage;
import lotus.syntax.SyntaxTree;

/**
 * Tree-sitter's reads of the open files (ADR 0122): a tree read is kept as the file's last, even
 * when its text has moved on, since the next read starts from it; a read that found no libraries
 * marks them missing, so nothing is read again and the lexers stay; once the text rests, a tree of
 * the current text is read whole again if it has an error and its folds are worked out ({@link
 * SettleTree}), kept only while the text is still that one.
 */
@Singleton
public final class TreesHandler implements Handler<TreesMessage> {

  @Override
  public Class<TreesMessage> owns() {
    return TreesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadTree.class, SettleTree.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, TreesMessage msg) {
    var t = s.lsp().structure().trees();
    return switch (msg) {
      case TreesMessage.Read(var file, var text, var tree) -> {
        var e = t.of(file);
        if (!tree.isOk()) {
          yield Next.of(TreesFollow.with(s, t.with(file, e.unasked(), TreesFollow.open(s))));
        }
        var found = tree.fold(x -> x, err -> Optional.<SyntaxTree>empty());
        if (found.isEmpty()) {
          yield Next.of(TreesFollow.with(s, new Trees(Map.of(), true)));
        }
        yield Next.of(
            TreesFollow.with(s, t.with(file, e.tree(found.get()), TreesFollow.open(s))));
      }
      case TreesMessage.Rested(var file, var text) -> {
        var kept = t.of(file).tree().filter(x -> x.text() == text && current(s, file, text));
        if (kept.isEmpty()) {
          yield Next.of(s);
        }
        var tree = kept.get();
        yield Next.of(
            s,
            Requests.ask(
                new SettleTree(tree),
                r ->
                    new TreesMessage.Settled(
                        file, r.fold(x -> x, err -> new Trees.Settled(tree, FoldRanges.NONE)))));
      }
      case TreesMessage.Settled(var file, var settled) -> {
        var tree = settled.tree();
        if (!current(s, file, tree.text())) {
          yield Next.of(s);
        }
        var e = t.of(file).tree(tree).folds(settled.folds(), tree.text());
        yield Next.of(TreesFollow.with(s, t.with(file, e, TreesFollow.open(s))));
      }
    };
  }

  private static boolean current(Studio s, Path file, Rope text) {
    return s.editors()
        .tab(file)
        .filter(x -> x instanceof Tab.Doc d && d.text() == text)
        .isPresent();
  }
}
