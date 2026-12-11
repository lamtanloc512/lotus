package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.SelectionRanges;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.Structure;
import lotus.studio.domain.lsp.StructureMessage;
import lotus.studio.domain.syntax.Trees;

/**
 * The shown text's structure (ADR 0120): its folding ranges asked of its server once the text
 * rests ({@link StructureFollows} schedules it), an answer for a text no longer the one asked about
 * dropped, an empty answer from a server still loading asked again after {@link Structure#RETRY};
 * and the editor's Expand Selection, whose places go to the server as one {@code
 * textDocument/selectionRange} question and whose answer goes back to the editor once. A file no
 * server serves is answered from its Tree-sitter tree when it has one of the asked text (ADR 0122),
 * else with no ranges, so the editor grows by its own rules.
 */
@Singleton
public final class StructureHandler implements Handler<StructureMessage> {

  @Override
  public Class<StructureMessage> owns() {
    return StructureMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(AskFolds.class, AskSelectionRanges.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, StructureMessage msg) {
    var c = s.lsp();
    var st = c.structure();
    return switch (msg) {
      case StructureMessage.FoldsDue(var file, var text) -> {
        var d = doc(s, file).filter(x -> CodeRules.served(c, x) && x.text().equals(text));
        var e = st.of(file).orElse(null);
        if (d.isEmpty() || e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        yield Next.of(
            s,
            Requests.ask(
                new AskFolds(file), r -> new StructureMessage.Folded(file, text, r)));
      }
      case StructureMessage.Folded(var file, var text, var folds) -> {
        var e = st.of(file).orElse(null);
        if (e == null || e.asking().filter(text::equals).isEmpty()) {
          yield Next.of(s);
        }
        if (!folds.isOk()) {
          var kept = new Structure.Entry(e.text(), true, Optional.empty(), e.folds());
          yield Next.of(s.lsp(c.structure(st.with(file, kept, open(s)))));
        }
        var given = folds.fold(x -> x, err -> List.<Lsp.Folding>of());
        var d = doc(s, file);
        if (given.isEmpty() && d.filter(x -> CodeRules.loading(c, x)).isPresent()) {
          yield Next.of(
              s, Cmd.after(Structure.RETRY, new StructureMessage.FoldsDue(file, text)));
        }
        var now = d.map(Tab.Doc::text).orElse(text);
        var placed = Structure.placed(text, given).moved(now);
        yield Next.of(s.lsp(c.structure(st.with(file, placed, open(s)))));
      }
      case StructureMessage.Expand(var file, var ask) -> {
        var d = doc(s, file);
        if (d.isEmpty() || !CodeRules.served(c, d.get())) {
          var ranges =
              d.flatMap(x -> Trees.grammar(s.inUse().options(), x.language())).isPresent()
                  ? st.trees().ranges(file, ask)
                  : SelectionRanges.none(ask);
          yield Next.of(s.lsp(c.structure(st.grown(new Structure.Grown(file, ranges)))));
        }
        yield Next.of(
            s,
            Requests.ask(
                new AskSelectionRanges(file, Structure.positions(ask)),
                r ->
                    new StructureMessage.Expanded(
                        file,
                        r.fold(
                            chains -> Structure.ranges(ask, chains),
                            err -> SelectionRanges.none(ask)))));
      }
      case StructureMessage.Expanded(var file, var ranges) ->
          Next.of(s.lsp(c.structure(st.grown(new Structure.Grown(file, ranges)))));
    };
  }

  private static Optional<Tab.Doc> doc(Studio s, Path file) {
    return s.editors().tab(file).filter(Tab.Doc.class::isInstance).map(Tab.Doc.class::cast);
  }

  /** The files open in the editor. */
  static Set<Path> open(Studio s) {
    var out = new HashSet<Path>();
    for (var t : s.editors().tabs()) {
      out.add(t.file());
    }
    return out;
  }
}
