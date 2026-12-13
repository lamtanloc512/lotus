package lotus.studio.application.outline;

import jakarta.inject.Singleton;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.outline.OutlineMessage;
import lotus.studio.domain.outline.OutlinePage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.search.ProjectSearchRules;

/**
 * The sidebar's Outline page: showing it (in place of the files, Git and Search, the sidebar shown
 * if hidden), folding its symbols, filtering them by the search field, and going to one, which the
 * language feature does ({@link LspMessage.GoTo}). Another page shown hides it ({@link
 * OutlineYields}). Asks no I/O.
 */
@Singleton
public final class OutlineHandler implements Handler<OutlineMessage> {

  @Override
  public Class<OutlineMessage> owns() {
    return OutlineMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of();
  }

  @Override
  public Next<Studio, Message> update(Studio s, OutlineMessage msg) {
    var o = s.outlinePage();
    return switch (msg) {
      case OutlineMessage.Show() -> {
        var g = s.git();
        var others = ProjectSearchRules.hide(s.git(g.page(g.page().shown(false))));
        yield Next.of(others.sidebar(true).outlinePage(o.shown(true)));
      }
      case OutlineMessage.Go(var symbol) ->
          Next.of(s, Requests.send(new LspMessage.GoTo(symbol.at())));
      case OutlineMessage.Fold(var key) -> {
        var folded = new HashSet<>(o.collapsed());
        if (!folded.remove(key)) {
          folded.add(key);
        }
        yield Next.of(s.outlinePage(o.collapsed(folded)));
      }
      case OutlineMessage.FoldAll(var fold) -> {
        if (!fold) {
          yield Next.of(s.outlinePage(o.collapsed(Set.of())));
        }
        var symbols =
            FindRules.doc(s).map(d -> s.lsp().outline().symbols(d.file())).orElse(List.of());
        var keys = new HashSet<>(o.collapsed());
        keys.addAll(OutlinePage.parents(symbols));
        yield Next.of(s.outlinePage(o.collapsed(keys)));
      }
      case OutlineMessage.Search(var query) -> Next.of(s.outlinePage(o.query(query)));
    };
  }
}
