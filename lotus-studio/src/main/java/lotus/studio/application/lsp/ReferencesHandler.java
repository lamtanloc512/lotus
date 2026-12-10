package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Popup;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ResultsTabs;
import lotus.studio.domain.search.FindRules;

/**
 * The results tabs and the popup of a short choice: Find References and Show Usages, the incoming
 * and outgoing calls, the places a question found more than one of, and the Problems tab, which
 * follows the servers' problems. An answer of a few places that are a choice opens as a popup at
 * the caret; more open as a results tab, which replaces the last one not pinned or kept. Going to a
 * place sends {@link LspMessage.GoTo}, so Go Back comes back to where the question was asked.
 */
@Singleton
public final class ReferencesHandler implements Handler<ReferencesMessage> {

  @Override
  public Class<ReferencesMessage> owns() {
    return ReferencesMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(AskPlaces.class, LoadPlaces.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ReferencesMessage msg) {
    return switch (msg) {
      case ReferencesMessage.FindReferences() ->
          ask(s, References.Kind.REFERENCES, References.Where.TAB);
      case ReferencesMessage.ShowUsages() ->
          ask(s, References.Kind.REFERENCES, References.Where.USAGES);
      case ReferencesMessage.ShowCalls(var incoming) ->
          ask(
              s,
              incoming ? References.Kind.INCOMING : References.Kind.OUTGOING,
              References.Where.TAB);
      case ReferencesMessage.ShowProblems() -> showProblems(s);
      case ReferencesMessage.Found(var query, var origin, var where, var result) ->
          result.fold(
              loaded -> found(s, query, origin, where, loaded),
              why ->
                  Notify.show(
                      s.notice(""),
                      Kit.Tone.ERROR,
                      "Could not list the " + References.plural(query.noun()),
                      why));
      case ReferencesMessage.Refresh(var tab) ->
          ResultsTabs.find(s.editors(), tab)
              .filter(r -> r.view().query().refreshable())
              .map(r -> {
                var q = r.view().query();
                return Next.<Studio, Message>of(
                    with(s, r.view(r.view().loading(true))),
                    Requests.ask(
                        new AskPlaces(q, ResultsTabs.root(s), ResultsTabs.openTexts(s)),
                        res -> new ReferencesMessage.Refreshed(tab, res)));
              })
              .orElse(Next.of(s));
      case ReferencesMessage.Refreshed(var tab, var result) ->
          ResultsTabs.find(s.editors(), tab)
              .map(r ->
                  result.fold(
                      loaded ->
                          Next.<Studio, Message>of(with(s, r.view(r.view().reloaded(loaded)))),
                      why ->
                          Notify.show(
                              with(s, r.view(r.view().loading(false))),
                              Kit.Tone.ERROR,
                              "Could not ask the server again",
                              why)))
              .orElse(Next.of(s));
      case ReferencesMessage.Fold(var tab, var file) ->
          edit(
              s,
              tab,
              v -> {
                var f = new HashSet<>(v.folded());
                if (!f.remove(file)) {
                  f.add(file);
                }
                return v.folded(f);
              });
      case ReferencesMessage.FoldAll(var tab, var fold) ->
          edit(
              s,
              tab,
              v ->
                  v.folded(
                      fold
                          ? v.groups().stream()
                              .map(References.Group::file)
                              .collect(Collectors.toSet())
                          : Set.of()));
      case ReferencesMessage.FoldSelected(var tab, var fold) ->
          edit(
              s,
              tab,
              v -> {
                var at = References.current(v);
                if (at.isEmpty()) {
                  return v;
                }
                var f = new HashSet<>(v.folded());
                if (fold) {
                  f.add(at.get().file());
                } else {
                  f.remove(at.get().file());
                }
                return v.folded(f);
              });
      case ReferencesMessage.Filter(var tab, var text) -> edit(s, tab, v -> v.filter(text));
      case ReferencesMessage.FilterSeverity(var tab, var severity) ->
          edit(
              s,
              tab,
              v ->
                  v.query().kind() == References.Kind.PROBLEMS
                      ? v.narrowed(new References.Narrowing(v.filter(), severity))
                      : v);
      case ReferencesMessage.Context(var tab, var lines) -> edit(s, tab, v -> v.context(lines));
      case ReferencesMessage.TogglePin(var tab) ->
          ResultsTabs.find(s.editors(), tab)
              .map(r -> Next.<Studio, Message>of(with(s, r.pinned(!r.pinned()))))
              .orElse(Next.of(s));
      case ReferencesMessage.FocusFilter(var tab) -> edit(s, tab, References.View::asking);
      case ReferencesMessage.Select(var tab, var hit) -> follow(s, tab, hit);
      case ReferencesMessage.Enter(var tab) ->
          ResultsTabs.find(s.editors(), tab)
              .flatMap(r -> References.current(r.view()))
              .map(h -> follow(s, tab, h))
              .orElse(Next.of(s));
      case ReferencesMessage.Move(var tab, var delta) ->
          edit(
              s,
              tab,
              v ->
                  v.selected(
                      References.step(References.navigable(v), References.current(v), delta)));
      case ReferencesMessage.Go(var delta) ->
          ResultsTabs.newest(s.editors())
              .map(r -> {
                var v = r.view();
                var to = References.step(References.navigable(v), References.current(v), delta);
                return to.map(h -> follow(s, r.file(), h)).orElse(Next.of(s));
              })
              .orElse(Next.of(s));
      case ReferencesMessage.Escape(var tab) ->
          ResultsTabs.find(s.editors(), tab)
              .flatMap(r -> r.view().origin())
              .filter(o -> s.editors().tab(o).isPresent())
              .map(o -> Next.<Studio, Message>of(s.editors(EditorRules.show(s.editors(), o))))
              .orElse(Next.of(s));
      case ReferencesMessage.ChoiceText(var text) -> choosing(s, c -> c.typed(text));
      case ReferencesMessage.ChoiceMove(var delta) -> choosing(s, c -> c.moved(delta));
      case ReferencesMessage.ChoiceEnter() ->
          CodeRules.choice(s.lsp())
              .map(p -> {
                var rows = p.choice().drawn().hits();
                var closed = s.lsp(s.lsp().popup(Optional.empty()));
                int i = p.choice().selected();
                return i < rows.size()
                    ? goTo(closed, rows.get(i))
                    : Next.<Studio, Message>of(closed);
              })
              .orElse(Next.of(s));
      case ReferencesMessage.ChoicePick(var hit) ->
          goTo(s.lsp(s.lsp().popup(Optional.empty())), hit);
      case ReferencesMessage.ChoiceTab() ->
          CodeRules.choice(s.lsp())
              .map(p -> {
                var c = p.choice();
                return found(
                    s.lsp(s.lsp().popup(Optional.empty())),
                    c.query(),
                    c.origin(),
                    References.Where.TAB,
                    c.loaded());
              })
              .orElse(Next.of(s));
      case ReferencesMessage.ProblemsDue(var problems) ->
          ResultsTabs.problemsTab(s.editors()).isPresent() && s.lsp().problems() == problems
              ? Next.of(s, readProblems(s, false))
              : Next.of(s);
      case ReferencesMessage.ProblemsRead(var show, var result) ->
          result.fold(
              loaded -> {
                var open = ResultsTabs.problemsTab(s.editors());
                if (open.isPresent()) {
                  var next = with(s, open.get().view(open.get().view().reloaded(loaded)));
                  return Next.<Studio, Message>of(
                      show
                          ? next.editors(EditorRules.show(next.editors(), open.get().file()))
                          : next);
                }
                return show
                    ? Next.<Studio, Message>of(added(s, problemsView(s, loaded), false))
                    : Next.<Studio, Message>of(s);
              },
              why ->
                  show
                      ? Notify.show(s, Kit.Tone.ERROR, "Could not list the problems", why)
                      : Next.of(s));
    };
  }

  /**
   * Asks the shown file's server {@code kind} of the symbol at the caret, to show as {@code where}.
   */
  private static Next<Studio, Message> ask(Studio s, References.Kind kind, References.Where where) {
    var d = FindRules.doc(s);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    var doc = d.get();
    var file = doc.file();
    var pos = Lsp.pos(doc.text(), Math.clamp(doc.caret().index(), 0, doc.text().length()));
    var q =
        switch (kind) {
          case INCOMING ->
              new References.Query(
                  kind, "incoming call", "Incoming calls", ResultsTabs.symbolAt(doc), file, pos);
          case OUTGOING ->
              new References.Query(
                  kind, "outgoing call", "Outgoing calls", ResultsTabs.symbolAt(doc), file, pos);
          default ->
              new References.Query(
                  References.Kind.REFERENCES,
                  "reference",
                  "References",
                  ResultsTabs.symbolAt(doc),
                  file,
                  pos);
        };
    var origin = Optional.of(file);
    return Next.of(
        s.notice(kind == References.Kind.REFERENCES ? "Finding references…" : "Finding calls…"),
        Requests.ask(
            new AskPlaces(q, ResultsTabs.root(s), ResultsTabs.openTexts(s)),
            r -> new ReferencesMessage.Found(q, origin, where, r)));
  }

  /**
   * The answer arrived: a popup for a short choice (or the usages popup), else an open tab of the
   * same references shown again, a replaced preview tab, or a new tab.
   */
  static Next<Studio, Message> found(
      Studio s,
      References.Query query,
      Optional<Path> origin,
      References.Where where,
      References.Loaded loaded) {
    var hits = loaded.hits();
    if (hits.isEmpty()) {
      return Notify.show(
          s.notice(""),
          Kit.Tone.INFO,
          "No "
              + References.plural(query.noun())
              + " found"
              + (query.symbol().isEmpty() ? "" : " for " + query.symbol()),
          "");
    }
    boolean popup =
        switch (where) {
          case TAB -> false;
          case CHOICE -> hits.size() <= References.POPUP_MAX;
          case USAGES -> true;
        };
    var from = origin.or(() -> FindRules.doc(s).map(Tab::file));
    if (popup && from.isPresent()) {
      var at =
          s.lsp()
              .caretAt()
              .map(a -> new Anchor(a.x(), a.y(), a.width(), a.height(), 0, a.spanY()))
              .orElse(new Anchor(320, 200, 1200, 800, 0, 20));
      var ordered =
          References.group(hits, query.file(), ResultsTabs.root(s)).stream()
              .flatMap(g -> g.hits().stream())
              .toList();
      var choice =
          new References.Choice(
              query,
              ordered,
              loaded.texts(),
              ResultsTabs.root(s),
              "",
              0,
              where == References.Where.USAGES,
              origin,
              loaded.found());
      return Next.of(
          s.notice("").lsp(s.lsp().popup(Optional.of(new Popup.Choose(from.get(), choice, at)))));
    }
    if (query.kind() == References.Kind.REFERENCES) {
      var reused = reuse(s, query, origin, loaded);
      if (reused.isPresent()) {
        return Next.of(reused.get());
      }
    }
    var view = References.View.of(query, loaded, ResultsTabs.root(s), origin);
    return Next.of(added(s.notice(""), view, true));
  }

  /**
   * {@code view} as a results tab, shown: in the place of the preview tab not pinned when there is
   * one ({@code preview}), else a new tab after the one shown.
   */
  private static Studio added(Studio s, References.View view, boolean preview) {
    var e = s.editors();
    if (preview) {
      for (var t : e.tabs()) {
        if (t instanceof Tab.Results old && !old.pinned() && old.preview()) {
          var tab = new Tab.Results(old.file(), view, true, false);
          return s.editors(
              EditorRules.show(EditorRules.results(e, old.file(), r -> tab), old.file()));
        }
      }
    }
    var tab = new Tab.Results(ResultsTabs.next(e.tabs()), view, preview, false);
    return s.editors(EditorRules.added(e, tab));
  }

  /** A results tab of the same symbol and the same places, shown again with the fresh answer. */
  private static Optional<Studio> reuse(
      Studio s, References.Query query, Optional<Path> origin, References.Loaded loaded) {
    if (loaded.found() != loaded.hits().size()) {
      return Optional.empty();
    }
    var hits = Set.copyOf(loaded.hits());
    for (var t : s.editors().tabs().reversed()) {
      if (!(t instanceof Tab.Results r)) {
        continue;
      }
      var v = r.view();
      if (v.query().kind() != References.Kind.REFERENCES
          || !v.query().symbol().equals(query.symbol())
          || v.found() != hits.size()
          || v.size() != hits.size()
          || !v.groups().stream().allMatch(g -> hits.containsAll(g.hits()))) {
        continue;
      }
      var tab = v.loading() ? r : r.view(v.reloaded(query, loaded, origin));
      var next = with(s.notice(""), tab);
      return Optional.of(next.editors(EditorRules.show(next.editors(), tab.file())));
    }
    return Optional.empty();
  }

  /**
   * Goes to {@code hit} of the results tab {@code tab}: the place chosen, the tab kept unless it
   * lists references, and the place the question was asked remembered for Go Back.
   */
  private static Next<Studio, Message> follow(Studio s, Path tab, References.Hit hit) {
    var found = ResultsTabs.find(s.editors(), tab);
    if (found.isEmpty()) {
      return Next.of(s);
    }
    var r = found.get();
    var selected = r.view(r.view().selected(Optional.of(hit)));
    if (r.view().query().kind() != References.Kind.REFERENCES) {
      selected = selected.kept();
    }
    var kept = with(s, selected);
    var next = kept;
    if (kept.editors().shown().filter(tab::equals).isPresent()) {
      var origin =
          r.view()
              .origin()
              .flatMap(o -> kept.editors().tab(o))
              .filter(t -> t instanceof Tab.Doc)
              .map(t -> CodeRules.here((Tab.Doc) t));
      next = next.lsp(CodeRules.jumped(next.lsp(), origin));
    }
    return goTo(next, hit);
  }

  private static Next<Studio, Message> goTo(Studio s, References.Hit hit) {
    return Next.of(
        s.notice(""), Requests.send(new LspMessage.GoTo(new Lsp.Location(hit.file(), hit.span()))));
  }

  /** Show Problems: the tab where it is, shown; else read the problems' files and open it. */
  private static Next<Studio, Message> showProblems(Studio s) {
    var open = ResultsTabs.problemsTab(s.editors());
    if (open.isPresent()) {
      return Next.of(s.editors(EditorRules.show(s.editors(), open.get().file())));
    }
    return Next.of(s, readProblems(s, true));
  }

  /** The command that reads the lines of the files with problems, as they are open or on disk. */
  private static Cmd<Message> readProblems(Studio s, boolean show) {
    var hits = References.problems(s.lsp().problems());
    var q = ResultsTabs.problems(ResultsTabs.root(s));
    return Requests.ask(
        new LoadPlaces(hits, q, ResultsTabs.root(s), ResultsTabs.openTexts(s)),
        r -> new ReferencesMessage.ProblemsRead(show, r));
  }

  private static References.View problemsView(Studio s, References.Loaded loaded) {
    return References.View.of(
        ResultsTabs.problems(ResultsTabs.root(s)),
        loaded,
        ResultsTabs.root(s),
        FindRules.doc(s).map(Tab::file));
  }

  private static Studio with(Studio s, Tab.Results r) {
    return s.editors(EditorRules.results(s.editors(), r.file(), x -> r));
  }

  private static Next<Studio, Message> edit(Studio s, Path tab, UnaryOperator<References.View> f) {
    return ResultsTabs.find(s.editors(), tab)
        .map(r -> Next.<Studio, Message>of(with(s, r.view(f.apply(r.view())))))
        .orElse(Next.of(s));
  }

  private static Next<Studio, Message> choosing(Studio s, UnaryOperator<References.Choice> f) {
    return CodeRules.choice(s.lsp())
        .map(p ->
            Next.<Studio, Message>of(
                s.lsp(s.lsp().popup(Optional.of(p.choice(f.apply(p.choice())))))))
        .orElse(Next.of(s));
  }
}
