package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Anchor;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Node;
import lotus.api.Result;
import lotus.api.Rope;
import lotus.api.TextRange;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.markdown.Browse;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.lsp.CodeRules;
import lotus.studio.domain.lsp.Goal;
import lotus.studio.domain.lsp.ImportPaths;
import lotus.studio.domain.lsp.JavaPackages;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.LspRules;
import lotus.studio.domain.lsp.LspState;
import lotus.studio.domain.lsp.MissingServer;
import lotus.studio.domain.lsp.Outline;
import lotus.studio.domain.lsp.OutlineRules;
import lotus.studio.domain.lsp.Popup;
import lotus.studio.domain.lsp.References;
import lotus.studio.domain.lsp.ReferencesMessage;
import lotus.studio.domain.lsp.ResultsTabs;
import lotus.studio.domain.lsp.ServerConfig;
import lotus.studio.domain.lsp.ServersMessage;
import lotus.studio.domain.search.FindMessage;
import lotus.studio.domain.search.FindRules;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.syntax.Languages;
import lotus.studio.domain.toasts.Toasts;

/**
 * The language servers' reports and lifecycle, and what they give the editor: problems and states
 * as they come ({@link LspRules#event}), a missing server said once per language, Restart Language
 * Servers; the completion list (asked, filtered, moved through, filled in, accepted) and the hover
 * card ({@link CodeRules}). An accepted completion's caret is placed by {@link FindMessage.Reveal}.
 */
@Singleton
public final class LspHandler implements Handler<LspMessage> {

  @Override
  public Class<LspMessage> owns() {
    return LspMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        SyncDocs.class,
        FindPackage.class,
        RestartServers.class,
        RecheckServers.class,
        Complete.class,
        ResolveCompletion.class,
        AskHover.class,
        FindPlaces.class,
        PrepareRename.class,
        RenameSymbol.class,
        FindActions.class,
        ResolveAction.class,
        RunAction.class,
        EditFiles.class,
        FormatDoc.class,
        LoadPlaces.class,
        AskSignature.class,
        AskHighlights.class,
        FormatLines.class,
        MakeServerSettings.class,
        FollowImport.class,
        Browse.class,
        FileSymbols.class,
        ProjectSymbols.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, LspMessage msg) {
    var c = s.lsp();
    return switch (msg) {
      case LspMessage.Event(Lsp.Notice(var title, var text)) ->
          Notify.show(s, Kit.Tone.WARNING, title, text);
      case LspMessage.Event(Lsp.Status(var language, var text)) -> {
        var next = s.lsp(LspRules.event(c, new Lsp.Status(language, text)));
        if (text.startsWith("No ")) {
          yield Notify.show(
              next,
              Kit.Tone.INFO,
              "No language server for " + language,
              text.substring(text.indexOf('(') + 1).replace(")", ""));
        }
        yield text.contains("failed")
            ? Notify.show(next, Kit.Tone.ERROR, "Language server failed", text)
            : Next.of(next);
      }
      case LspMessage.Event(Lsp.Untrusted(var question)) -> TrustHandler.ask(s, question, false);
      case LspMessage.Event(Lsp.ApplyEdit(var label, var edit, var sent)) -> edit(s, label, edit);
      case LspMessage.Event(var e) -> Next.of(s.lsp(LspRules.event(c, e)));
      case LspMessage.Synced(var missing) -> told(s, missing);
      case LspMessage.Recheck() -> {
        var waiting = LspRules.waiting(c);
        var reopen = LspRules.reopen(waiting.isEmpty() ? List.of() : s.editors().tabs(), c.seq());
        yield Next.of(
            s.lsp(LspRules.unwait(c, waiting).seq(reopen.seq())),
            Requests.ask(
                new RecheckServers(s.folder().root(), reopen.updates(), waiting),
                LspMessage.Rechecked::new));
      }
      case LspMessage.Rechecked(var missing) -> told(s, missing);
      case LspMessage.ServerMenu(var at) -> Next.of(s.lsp(c.menu(Optional.of(at))));
      case LspMessage.CloseServerMenu() -> Next.of(s.lsp(c.menu(Optional.empty())));
      case LspMessage.ShowServers() ->
          Next.of(
              s.lsp(c.menu(Optional.empty()))
                  .settingsPage(Optional.of(new SettingsPage(Setting.Section.SERVERS, ""))));
      case LspMessage.Restart() -> {
        var reopen = LspRules.reopen(s.editors().tabs(), c.seq());
        yield Next.of(
            s.lsp(c.problems(Map.of()).status(Map.of()).seq(reopen.seq()).menu(Optional.empty()))
                .notice("Restarting the language servers…"),
            Requests.ask(
                new RestartServers(s.folder().root(), reopen.updates()),
                LspMessage.Restarted::new));
      }
      case LspMessage.Restarted(var missing) ->
          missing.fold(
              found -> told(s.notice("Language servers restarted"), missing),
              why -> Next.of(s.notice("Language servers did not restart: " + why)));
      case LspMessage.CaretAt(var at) -> Next.of(s.lsp(c.caretAt(Optional.of(at))));
      case LspMessage.Complete() -> FindRules.doc(s).map(d -> complete(s, d)).orElse(Next.of(s));
      case LspMessage.Completed(var file, var from, var items) -> {
        var d = FindRules.doc(s).filter(x -> x.file().equals(file));
        var list =
            d.flatMap(x ->
                CodeRules.completed(
                    x,
                    from,
                    items.fold(all -> all, e -> List.of()),
                    c.caretAt().orElse(new Anchor(0, 0, 0, 0))));
        var shown = s.lsp(c.popup(list));
        yield Next.of(shown, resolveChosen(shown));
      }
      case LspMessage.Resolved(var file, var ref, var item) -> {
        var list = CodeRules.completions(c).filter(l -> l.file().equals(file));
        if (list.isEmpty() || !item.isOk()) {
          yield Next.of(s);
        }
        var filled = CodeRules.resolved(list.get(), ref, item.fold(x -> x, e -> null));
        yield Next.of(s.lsp(c.popup(Optional.of(filled))));
      }
      case LspMessage.Move(var delta) -> {
        var d = FindRules.doc(s);
        var list = CodeRules.completions(c);
        if (d.isEmpty() || list.isEmpty()) {
          yield Next.of(s);
        }
        var moved = s.lsp(c.popup(Optional.of(CodeRules.move(list.get(), d.get(), delta))));
        yield Next.of(moved, resolveChosen(moved));
      }
      case LspMessage.Accept() ->
          CodeRules.completions(c).map(list -> accept(s, list, list.selected())).orElse(Next.of(s));
      case LspMessage.AcceptAt(var i) ->
          CodeRules.completions(c).map(list -> accept(s, list, i)).orElse(Next.of(s));
      case LspMessage.Dismiss() ->
          Next.of(c.popup().isEmpty() ? s : s.lsp(c.popup(Optional.empty())));
      case LspMessage.Hovered(var index, var at) -> hovered(s, index, at);
      case LspMessage.HoverMoved(var index, var at) -> {
        var h = CodeRules.hover(c);
        if (h.isEmpty()) {
          yield Next.of(s);
        }
        boolean on = FindRules.doc(s).filter(d -> h.get().covers(d.file(), index)).isPresent();
        yield on ? Next.of(s.lsp(c.popup(Optional.of(h.get().staying())))) : leave(s);
      }
      case LspMessage.CardOver(var over) -> {
        var h = CodeRules.hover(c);
        yield over && h.isPresent()
            ? Next.of(s.lsp(c.popup(Optional.of(h.get().staying()))))
            : over ? Next.of(s) : leave(s);
      }
      case LspMessage.HoverGrace(var file, var leaves) ->
          Next.of(
              CodeRules.hover(c)
                  .filter(h -> h.file().equals(file) && h.away() && h.leaves() == leaves)
                  .map(h -> s.lsp(c.popup(Optional.empty())))
                  .orElse(s));
      case LspMessage.HoverShown(var file, var text, var over, var index, var said) -> {
        var current = FindRules.doc(s).filter(d -> d.file().equals(file) && d.text() == text);
        if (current.isEmpty()) {
          yield Next.of(s);
        }
        var next =
            CodeRules.hoverShown(c, file, over, index, said.fold(x -> x, e -> Optional.empty()));
        yield Next.of(next == c ? s : s.lsp(next));
      }
      case LspMessage.OpenLink(var target) -> openLink(s, target);
      case LspMessage.Find(var goal) when goal == Goal.REFERENCES ->
          Next.of(s, Requests.send(new ReferencesMessage.FindReferences()));
      case LspMessage.Find(var goal) ->
          FindRules.doc(s).map(d -> find(s, d, goal, d.caret().index())).orElse(Next.of(s));
      case LspMessage.Found(var goal, var file, var index, var places) ->
          places.fold(
              list -> found(s, goal, list.stream().distinct().toList()),
              why -> Next.of(s.notice("Go to " + goal.label() + " failed: " + why)));
      case LspMessage.GoTo(var place) -> go(s, place);
      case LspMessage.Back() -> step(s, false);
      case LspMessage.Forward() -> step(s, true);
      case LspMessage.CommandClicked(var index, var at) ->
          FindRules.doc(s)
              .filter(d -> index >= 0)
              .map(d ->
                  JavaPackages.clicked(d.file().getFileName().toString(), d.text(), index)
                      .map(name -> revealPackage(s, name))
                      .orElseGet(() ->
                          importAt(c, d, index)
                              .map(r -> {
                                var file = d.file();
                                var pos = Lsp.pos(d.text(), index);
                                var path = d.text().slice(r.start(), r.end()).toString();
                                return Next.<Studio, Message>of(
                                    s.notice("Looking for the definition\u2026"),
                                    Requests.ask(
                                        new FollowImport(file, pos, path),
                                        f -> new LspMessage.ImportFollowed(file, pos, path, f)));
                              })
                              .orElseGet(() -> find(s, d, Goal.DEFINITION, index))))
              .orElse(Next.of(s));
      case LspMessage.PackageFound(var name, var folder) ->
          folder.fold(
              f ->
                  f.map(p ->
                          Next.<Studio, Message>of(
                              s, Requests.send(new PanelMessage.RevealInPanel(p))))
                      .orElseGet(() -> noPackage(s, name)),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not look for " + name, e));
      case LspMessage.ImportFollowed(var file, var at, var path, var found) ->
          found.fold(
              f -> {
                if (f.missing().isPresent()) {
                  var root = s.folder().root();
                  var missing = f.missing().get();
                  return Notify.show(
                      s.notice(""),
                      Kit.Tone.INFO,
                      "Nothing at "
                          + root.filter(missing::startsWith)
                              .map(x -> x.relativize(missing).toString())
                              .orElse(missing.toString()),
                      "The import names a file that is not on the disk, such as built output not"
                          + " built yet.");
                }
                if (!f.places().isEmpty() || f.link().isEmpty()) {
                  return found(s, Goal.DEFINITION, f.places());
                }
                return openLink(s.notice(""), f.link().get());
              },
              why -> Next.of(s.notice("Go to definition failed: " + why)));
      case LspMessage.LinkOver(var index, var at) -> {
        var d = FindRules.doc(s);
        var link =
            d.filter(x -> index >= 0 && CodeRules.served(c, x))
                .flatMap(x ->
                    importAt(c, x, index)
                        .or(() ->
                            Languages.names(x.language(), x.text(), index)
                                ? Lsp.wordAt(x.text(), index)
                                : Optional.empty())
                        .map(r -> new LspState.Link(x.file(), x.text(), r)));
        yield link.equals(c.link()) ? Next.of(s) : Next.of(s.lsp(c.link(link)));
      }
      case LspMessage.Rename() ->
          FindRules.doc(s)
              .map(d -> {
                var file = d.file();
                var text = d.text();
                int at = Math.clamp(d.caret().index(), 0, text.length());
                return Next.<Studio, Message>of(
                    s,
                    Requests.ask(
                        new PrepareRename(file, Lsp.pos(text, at)),
                        r -> new LspMessage.RenamePrepared(file, text, at, r)));
              })
              .orElse(Next.of(s));
      case LspMessage.RenamePrepared(var file, var text, var at, var answer) -> {
        var d = FindRules.doc(s).filter(x -> x.file().equals(file) && x.text() == text);
        if (d.isEmpty()) {
          yield Next.of(s);
        }
        yield answer.fold(
            a ->
                switch (a) {
                  case Lsp.Unrenamable u -> Next.of(s.notice("This cannot be renamed"));
                  case Lsp.Renamable(var span, var name) ->
                      Next.of(
                          s.lsp(
                              c.renaming(
                                  Optional.of(
                                      new LspState.Renaming(file, text, span.start(), name)))));
                  case Lsp.Unprepared u ->
                      Lsp.wordAt(text, Math.max(0, at - (CodeRules.onWord(text, at) ? 0 : 1)))
                          .map(r ->
                              Next.<Studio, Message>of(
                                  s.lsp(
                                      c.renaming(
                                          Optional.of(
                                              new LspState.Renaming(
                                                  file,
                                                  text,
                                                  Lsp.pos(text, r.start()),
                                                  text.slice(r.start(), r.end()).toString()))))))
                          .orElse(Next.of(s.notice("Nothing to rename here")));
                },
            why -> Next.of(s.notice("Rename failed: " + why)));
      }
      case LspMessage.RenameText(var name) ->
          Next.of(c.renaming().map(r -> s.lsp(c.renaming(Optional.of(r.name(name))))).orElse(s));
      case LspMessage.RenameCancel() ->
          Next.of(c.renaming().isEmpty() ? s : s.lsp(c.renaming(Optional.empty())));
      case LspMessage.RenameConfirm() -> {
        var r = c.renaming();
        if (r.isEmpty() || r.get().name().isBlank()) {
          yield Next.of(s);
        }
        var d = FindRules.doc(s).filter(x -> x.file().equals(r.get().file()));
        if (d.isEmpty() || d.get().text() != r.get().text()) {
          yield Next.of(
              s.lsp(c.renaming(Optional.empty())).notice("The file changed; rename again"));
        }
        var name = r.get().name().strip();
        yield Next.of(
            s.lsp(c.renaming(Optional.empty())).notice("Renaming to " + name + "…"),
            Requests.ask(
                new RenameSymbol(r.get().file(), r.get().at(), name),
                e -> new LspMessage.Edit("Rename to " + name, e)));
      }
      case LspMessage.Edit(var what, var edit) ->
          edit.fold(
              e -> edit(s.notice(""), what, e), why -> Next.of(s.notice(what + " failed: " + why)));
      case LspMessage.EditWritten(var what, var failed) ->
          failed.fold(
              list ->
                  Next.of(
                      list.isEmpty()
                          ? s
                          : s.notice(what + ": could not change " + String.join(", ", list))),
              why -> Next.of(s.notice(what + " failed: " + why)));
      case LspMessage.QuickFix() ->
          FindRules.doc(s)
              .map(d -> {
                var file = d.file();
                var text = d.text();
                int a = Math.clamp(d.caret().anchor(), 0, text.length());
                int b = Math.clamp(d.caret().index(), 0, text.length());
                var span =
                    new Lsp.Span(Lsp.pos(text, Math.min(a, b)), Lsp.pos(text, Math.max(a, b)));
                var problems = Lsp.touching(c.of(file), span);
                return Next.<Studio, Message>of(
                    s,
                    Requests.ask(
                        new FindActions(file, span, problems),
                        r -> new LspMessage.ActionsFound(file, text, r)));
              })
              .orElse(Next.of(s));
      case LspMessage.ActionsFound(var file, var text, var actions) -> {
        var d = FindRules.doc(s).filter(x -> x.file().equals(file) && x.text() == text);
        if (d.isEmpty()) {
          yield Next.of(s);
        }
        yield actions.fold(
            list ->
                list.isEmpty()
                    ? Next.of(s.notice("No actions here"))
                    : Next.of(
                        s.lsp(
                            c.popup(
                                Optional.of(
                                    new Popup.Actions(
                                        file,
                                        list,
                                        0,
                                        c.caretAt().orElse(new Anchor(0, 0, 0, 0))))))),
            why -> Next.of(s.notice("Quick fix failed: " + why)));
      }
      case LspMessage.ActionMove(var delta) -> {
        var a = CodeRules.actions(c);
        if (a.isEmpty()) {
          yield Next.of(s);
        }
        int n = a.get().all().size();
        yield Next.of(
            s.lsp(
                c.popup(
                    Optional.of(a.get().selected(Math.floorMod(a.get().selected() + delta, n))))));
      }
      case LspMessage.ActionPick(var index) -> {
        var a = CodeRules.actions(c);
        int i = a.map(x -> index.orElse(x.selected())).orElse(-1);
        if (a.isEmpty() || i < 0 || i >= a.get().all().size()) {
          yield Next.of(s);
        }
        var closed = s.lsp(c.popup(Optional.empty()));
        yield act(closed, a.get().file(), a.get().all().get(i), true);
      }
      case LspMessage.ActionResolved(var file, var action) ->
          action.fold(
              x -> act(s, file, x, false), why -> Next.of(s.notice("The action failed: " + why)));
      case LspMessage.ActionRan(var title, var ran) ->
          ran.fold(ok -> Next.of(s), why -> Next.of(s.notice(title + " failed: " + why)));
      case LspMessage.AskSignature() ->
          FindRules.doc(s).map(d -> signature(s, d, true)).orElse(Next.of(s));
      case LspMessage.Signed(var file, var text, var caret, var byHand, var sig) -> {
        var d =
            FindRules.doc(s)
                .filter(x -> x.file().equals(file) && x.text() == text)
                .filter(x -> x.caret().index() == caret || !byHand);
        if (d.isEmpty()
            || c.popup()
                .filter(p -> p instanceof Popup.Completions || p instanceof Popup.Actions)
                .isPresent()) {
          yield Next.of(s);
        }
        var closed = CodeRules.signature(c).isPresent() ? s.lsp(c.popup(Optional.empty())) : s;
        if (!sig.isOk() && byHand) {
          yield Notify.show(
              closed, Kit.Tone.ERROR, "Signature help failed", sig.fold(x -> "", e -> e));
        }
        var found = sig.fold(x -> x, e -> Optional.<Lsp.Signature>empty());
        if (found.isEmpty()) {
          yield byHand ? Next.of(closed.notice("No signature here")) : Next.of(closed);
        }
        var at = c.caretAt().orElse(new Anchor(0, 0, 0, 0));
        yield Next.of(
            s.lsp(
                c.popup(
                    Optional.of(
                        new Popup.Signature(file, found.get(), Lsp.pos(text, caret).line(), at)))));
      }
      case LspMessage.HighlightDue(var file, var caret) ->
          FindRules.doc(s)
              .filter(d -> d.file().equals(file) && d.caret().index() == caret)
              .filter(d -> CodeRules.served(c, d))
              .map(d -> {
                var text = d.text();
                return Next.<Studio, Message>of(
                    s,
                    Requests.ask(
                        new AskHighlights(file, Lsp.pos(text, caret)),
                        r -> new LspMessage.Highlighted(file, text, caret, r)));
              })
              .orElse(Next.of(s));
      case LspMessage.Highlighted(var file, var text, var caret, var spans) -> {
        var d =
            FindRules.doc(s)
                .filter(x -> x.file().equals(file) && x.text() == text)
                .filter(x -> x.caret().index() == caret);
        if (d.isEmpty()) {
          yield Next.of(s);
        }
        var ranges = Lsp.ranges(text, spans.fold(x -> x, e -> List.<Lsp.Span>of()));
        var h =
            ranges.isEmpty()
                ? Optional.<LspState.Highlights>empty()
                : Optional.of(new LspState.Highlights(file, text, ranges));
        yield Next.of(h.equals(c.highlights()) ? s : s.lsp(c.highlights(h)));
      }
      case LspMessage.EditServerSettings() ->
          s.folder()
              .root()
              .map(r ->
                  Next.<Studio, Message>of(
                      s,
                      Requests.ask(
                          new MakeServerSettings(r.resolve(".lotuspad").resolve(ServerConfig.FILE)),
                          LspMessage.ServerSettingsReady::new)))
              .orElse(Next.of(s));
      case LspMessage.ServerSettingsReady(var file) ->
          file.fold(
              f -> Next.<Studio, Message>of(s, Requests.send(new EditorMessage.Open(f))),
              why ->
                  Notify.show(s, Kit.Tone.ERROR, "Could not make the server settings file", why));
      case LspMessage.FormatSelection() ->
          FindRules.doc(s)
              .map(d -> {
                if (d.caret().selected() == 0) {
                  return Next.<Studio, Message>of(
                      s.notice("Select some lines first to format them"));
                }
                var file = d.file();
                var text = d.text();
                var indent = d.indent();
                var range = CodeRules.touchedLines(text, d.caret().anchor(), d.caret().index());
                return Next.<Studio, Message>of(
                    s,
                    Requests.ask(
                        new FormatLines(file, range, indent.columns(), !indent.tabs()),
                        r -> new LspMessage.Formatted(file, text, r)));
              })
              .orElse(Next.of(s));
      case LspMessage.Format() ->
          FindRules.doc(s)
              .map(d -> {
                var file = d.file();
                var text = d.text();
                var indent = d.indent();
                return Next.<Studio, Message>of(
                    s,
                    Requests.ask(
                        new FormatDoc(file, indent.columns(), !indent.tabs()),
                        r -> new LspMessage.Formatted(file, text, r)));
              })
              .orElse(Next.of(s));
      case LspMessage.Formatted(var file, var before, var edits) ->
          edits.fold(
              list -> {
                var d = FindRules.doc(s).filter(x -> x.file().equals(file) && x.text() == before);
                if (d.isEmpty() || list.isEmpty()) {
                  return Next.<Studio, Message>of(
                      s.notice(list.isEmpty() ? "Already formatted" : ""));
                }
                var text = before.toString();
                var forDoc = Lsp.forDocument(list);
                int caret = Lsp.mapIndex(text, forDoc, d.get().caret().index());
                return Next.<Studio, Message>of(
                    s.editors(
                            EditorRules.edited(s.editors(), file, Rope.of(Lsp.apply(text, forDoc))))
                        .notice("Formatted"),
                    Requests.send(new FindMessage.Reveal(file, new TextRange(caret, caret))));
              },
              why -> Next.of(s.notice("Could not format: " + why)));
      case LspMessage.Symbols(var project) -> {
        long g = c.symbols().map(p -> p.generation() + 1).orElse(1L);
        if (project) {
          yield Next.of(
              s.lsp(
                  c.symbols(
                      Optional.of(new LspState.SymbolPicker(true, "", List.of(), 0, g, false)))));
        }
        var d = FindRules.doc(s);
        if (d.isEmpty()) {
          yield Next.of(s);
        }
        yield Next.of(
            s.lsp(
                c.symbols(
                    Optional.of(new LspState.SymbolPicker(false, "", List.of(), 0, g, true)))),
            Requests.ask(new FileSymbols(d.get().file()), r -> new LspMessage.SymbolsFound(g, r)));
      }
      case LspMessage.SymbolTyped(var query) -> {
        var p = c.symbols();
        if (p.isEmpty()) {
          yield Next.of(s);
        }
        var x = p.get();
        if (!x.project()) {
          yield Next.of(
              s.lsp(
                  c.symbols(
                      Optional.of(
                          new LspState.SymbolPicker(
                              false, query, x.all(), 0, x.generation(), x.waiting())))));
        }
        long g = x.generation() + 1;
        yield Next.of(
            s.lsp(
                c.symbols(
                    Optional.of(
                        new LspState.SymbolPicker(true, query, x.all(), 0, g, !query.isBlank())))),
            query.isBlank()
                ? Cmd.none()
                : Cmd.after(CodeRules.SYMBOLS_REST, new LspMessage.SymbolsDue(g)));
      }
      case LspMessage.SymbolsDue(var g) ->
          c.symbols()
              .filter(p -> p.project() && p.generation() == g)
              .map(p ->
                  Next.<Studio, Message>of(
                      s,
                      Requests.ask(
                          new ProjectSymbols(p.query()), r -> new LspMessage.SymbolsFound(g, r))))
              .orElse(Next.of(s));
      case LspMessage.SymbolsFound(var g, var found) ->
          c.symbols()
              .filter(p -> p.generation() == g)
              .map(p ->
                  found.fold(
                      list ->
                          Next.<Studio, Message>of(
                              s.lsp(
                                  c.symbols(
                                      Optional.of(
                                          new LspState.SymbolPicker(
                                              p.project(), p.query(), list, 0, g, false))))),
                      why ->
                          Next.<Studio, Message>of(
                              s.lsp(c.symbols(Optional.empty()))
                                  .notice("Could not search the symbols: " + why))))
              .orElse(Next.of(s));
      case LspMessage.SymbolMove(var delta) ->
          c.symbols()
              .map(p -> {
                int n = Math.min(p.shown().size(), LspState.SymbolPicker.LIMIT);
                return Next.<Studio, Message>of(
                    s.lsp(
                        c.symbols(
                            Optional.of(
                                p.selected(n == 0 ? 0 : Math.floorMod(p.selected() + delta, n))))));
              })
              .orElse(Next.of(s));
      case LspMessage.SymbolPick(var index) -> {
        var p = c.symbols();
        var rows = p.map(LspState.SymbolPicker::shown).orElse(List.of());
        int i = p.map(x -> index.orElse(x.selected())).orElse(-1);
        yield i < 0 || i >= rows.size()
            ? Next.of(s)
            : go(s.lsp(c.symbols(Optional.empty())), rows.get(i).at());
      }
      case LspMessage.SymbolsClose() ->
          Next.of(c.symbols().isEmpty() ? s : s.lsp(c.symbols(Optional.empty())));
      case LspMessage.OutlineDue(var file, var text) -> {
        boolean asking =
            c.outline() instanceof Outline.Asking a
                && a.about(file, text)
                && FindRules.doc(s)
                    .filter(d -> d.file().equals(file) && d.text().equals(text))
                    .filter(d -> CodeRules.served(c, d))
                    .isPresent();
        yield asking
            ? Next.of(
                s,
                Requests.ask(
                    new FileSymbols(file), r -> new LspMessage.OutlineListed(file, text, r)))
            : Next.of(s);
      }
      case LspMessage.OutlineListed(var file, var text, var symbols) -> {
        if (!(c.outline() instanceof Outline.Asking a) || !a.about(file, text)) {
          yield Next.of(s);
        }
        yield symbols.fold(
            list ->
                list.isEmpty()
                        && FindRules.doc(s)
                            .filter(d -> d.file().equals(file) && CodeRules.loading(c, d))
                            .isPresent()
                    ? Next.<Studio, Message>of(
                        s, Cmd.after(OutlineRules.RETRY, new LspMessage.OutlineDue(file, text)))
                    : Next.<Studio, Message>of(
                        s.lsp(c.outline(new Outline.Ready(file, text, list)))),
            why -> Next.of(s.lsp(c.outline(new Outline.Failed(file, text, why)))));
      }
      case LspMessage.NextProblem(var forward) ->
          FindRules.doc(s)
              .flatMap(d -> CodeRules.nextProblem(c, d, forward).map(r -> Map.entry(d.file(), r)))
              .map(e -> Next.of(s, Requests.send(new FindMessage.Reveal(e.getKey(), e.getValue()))))
              .orElseGet(() -> Next.of(s));
    };
  }

  private static Next<Studio, Message> told(Studio s, Result<List<MissingServer>> missing) {
    return missing.fold(found -> told(s, found), why -> Next.of(s));
  }

  /**
   * Says, once per language, that no server serves a file just opened: a built-in one is fetched by
   * itself; one Lotus Studio can fetch is offered with an Install button; else the line that
   * installs it, with a button that runs it in a terminal, where there is one for this platform.
   */
  static Next<Studio, Message> told(Studio s, List<MissingServer> missing) {
    Next<Studio, Message> out = Next.of(s);
    for (var x : missing) {
      var now = out.state();
      var language = x.language();
      if (now.lsp().told().contains(language)) {
        continue;
      }
      if (x.auto()) {
        var told = new HashSet<>(now.lsp().told());
        told.add(language);
        out =
            Next.of(
                now.lsp(now.lsp().told(told)),
                out.cmd().combine(Requests.send(new ServersMessage.Install(language))));
        continue;
      }
      var noted = now.lsp(LspRules.missing(now.lsp(), List.of(x)));
      var title = "No language server for " + language;
      var toast =
          x.managed()
              ? Notify.show(
                  noted,
                  Kit.Tone.INFO,
                  title,
                  "Lotus Studio can download " + x.server() + " and keep it up to date.",
                  Optional.of(new Toasts.Action("Install", new ServersMessage.Install(language))))
              : Notify.show(
                  noted,
                  Kit.Tone.INFO,
                  title,
                  x.install()
                      .map(line -> "Lotus Studio can install " + x.server() + " with: " + line)
                      .orElse(
                          "Install " + x.server() + " and Lotus Studio starts it for these files."),
                  x.install()
                      .map(line ->
                          new Toasts.Action(
                              "Install", new ServersMessage.InstallByHand(language, line))));
      out = Next.of(toast.state(), out.cmd().combine(toast.cmd()));
    }
    return out;
  }

  /**
   * Asks for the signature of the call at {@code d}'s caret; {@code byHand} when the user asked, so
   * a failure or nothing found is said.
   */
  static Next<Studio, Message> signature(Studio s, Tab.Doc d, boolean byHand) {
    var file = d.file();
    var text = d.text();
    int caret = Math.clamp(d.caret().index(), 0, text.length());
    return Next.of(
        s,
        Requests.ask(
            new AskSignature(file, Lsp.pos(text, caret)),
            r -> new LspMessage.Signed(file, text, caret, byHand, r)));
  }

  /** Asks for the completions at {@code d}'s caret, for the word that ends there. */
  static Next<Studio, Message> complete(Studio s, Tab.Doc d) {
    var file = d.file();
    int caret = Math.clamp(d.caret().index(), 0, d.text().length());
    int from = Lsp.wordStart(d.text(), caret);
    return Next.of(
        s,
        Requests.ask(
            new Complete(file, Lsp.pos(d.text(), caret)),
            r -> new LspMessage.Completed(file, from, r)));
  }

  /**
   * Asks the server to fill in the row chosen in the list {@code s} shows, when it can say more.
   */
  private static Cmd<Message> resolveChosen(Studio s) {
    var list = CodeRules.completions(s.lsp());
    var d = list.flatMap(l -> FindRules.doc(s).filter(x -> x.file().equals(l.file())));
    if (d.isEmpty()) {
      return Cmd.none();
    }
    var chosen = CodeRules.chosen(list.get(), d.get()).filter(Lsp.Completion::unresolved);
    if (chosen.isEmpty()) {
      return Cmd.none();
    }
    var file = d.get().file();
    var item = chosen.get();
    return Requests.ask(
        new ResolveCompletion(file, item), r -> new LspMessage.Resolved(file, item.ref(), r));
  }

  private static Next<Studio, Message> accept(Studio s, Popup.Completions list, int i) {
    var closed = s.lsp(s.lsp().popup(Optional.empty()).typed(false));
    var d = FindRules.doc(s).filter(x -> x.file().equals(list.file()));
    var done = d.flatMap(x -> CodeRules.accept(list, x, i));
    if (done.isEmpty()) {
      return Next.of(closed);
    }
    var file = list.file();
    var typed =
        closed.editors(EditorRules.edited(closed.editors(), file, Rope.of(done.get().text())));
    int caret = done.get().caret();
    return Next.of(typed, Requests.send(new FindMessage.Reveal(file, new TextRange(caret, caret))));
  }

  private static Next<Studio, Message> leave(Studio s) {
    var h = CodeRules.hover(s.lsp());
    if (h.isEmpty() || h.get().away()) {
      return Next.of(s);
    }
    var gone = h.get().leaving();
    return Next.of(
        s.lsp(s.lsp().popup(Optional.of(gone))),
        Cmd.after(CodeRules.HOVER_GRACE, new LspMessage.HoverGrace(gone.file(), gone.leaves())));
  }

  /** The pointer rested on {@code index} of the shown text, or the hover ended. */
  private static Next<Studio, Message> hovered(Studio s, int index, Anchor at) {
    var c = s.lsp();
    if (index == Node.Editor.Assist.HOVER_LEFT) {
      return leave(s);
    }
    if (index < 0) {
      return Next.of(CodeRules.hover(c).isPresent() ? s.lsp(c.popup(Optional.empty())) : s);
    }
    var doc = FindRules.doc(s);
    if (doc.isEmpty()
        || c.popup()
            .filter(p -> p instanceof Popup.Completions || p instanceof Popup.Actions)
            .isPresent()) {
      return Next.of(s);
    }
    var d = doc.get();
    var open = CodeRules.hover(c).filter(h -> h.covers(d.file(), index));
    if (open.isPresent()) {
      return Next.of(s.lsp(c.popup(Optional.of(open.get().staying()))));
    }
    var here = CodeRules.problemsAt(c, d.file(), d.text(), index);
    var over = CodeRules.overAt(d.text(), index, here);
    if (!CodeRules.served(c, d) || !Languages.names(d.language(), d.text(), index)) {
      return Next.of(
          here.isEmpty()
              ? s
              : s.lsp(
                  c.popup(
                      Optional.of(
                          new Popup.Hover(d.file(), "", here, at, over, true, false, 0, false)))));
    }
    boolean name = true;
    var file = d.file();
    var text = d.text();
    return Next.of(
        s.lsp(
            c.popup(Optional.of(new Popup.Hover(file, "", here, at, over, false, false, 0, name)))),
        Requests.ask(
            new AskHover(file, Lsp.pos(text, index)),
            r -> new LspMessage.HoverShown(file, text, over, index, r)));
  }

  /** Asks the servers where {@code goal} goes from {@code index} of {@code d}. */
  private static Next<Studio, Message> find(Studio s, Tab.Doc d, Goal goal, int index) {
    var file = d.file();
    int at = Math.clamp(index, 0, d.text().length());
    return Next.of(
        s.notice("Looking for the " + goal.label() + "…"),
        Requests.ask(
            new FindPlaces(file, Lsp.pos(d.text(), at), goal),
            r -> new LspMessage.Found(goal, file, at, r)));
  }

  /**
   * What the servers found: none said, one gone to, more read and offered as a choice at the caret
   * (a results tab when there are many).
   */
  private static Next<Studio, Message> found(Studio s, Goal goal, List<Lsp.Location> places) {
    if (places.isEmpty()) {
      return Next.of(s.notice("No " + goal.label() + " found"));
    }
    if (places.size() == 1) {
      return go(s.notice(""), places.getFirst());
    }
    var d = FindRules.doc(s);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    var doc = d.get();
    var file = doc.file();
    var at = Lsp.pos(doc.text(), Math.clamp(doc.caret().index(), 0, doc.text().length()));
    var q =
        new References.Query(
            References.Kind.PLACES,
            goal.label(),
            References.title(goal.label()),
            ResultsTabs.symbolAt(doc),
            file,
            at);
    return Next.of(
        s.notice(""),
        Requests.ask(
            new LoadPlaces(
                References.hits(places), q, ResultsTabs.root(s), ResultsTabs.openTexts(s)),
            r -> new ReferencesMessage.Found(q, Optional.of(file), References.Where.CHOICE, r)));
  }

  /** Goes to {@code place}, remembering the caret's place for Go Back. */
  private static Next<Studio, Message> go(Studio s, Lsp.Location place) {
    var from = FindRules.doc(s).map(CodeRules::here);
    return show(s.lsp(CodeRules.jumped(s.lsp(), from)), place);
  }

  private static Next<Studio, Message> step(Studio s, boolean forward) {
    var d = FindRules.doc(s);
    if (d.isEmpty()) {
      return Next.of(s);
    }
    return CodeRules.step(s.lsp(), CodeRules.here(d.get()), forward)
        .map(e -> show(s.lsp(e.getKey()), e.getValue()))
        .orElse(Next.of(s));
  }

  /** Opens {@code place}'s file, then selects it there once its text is in ({@code LspFollows}). */
  private static Next<Studio, Message> show(Studio s, Lsp.Location place) {
    return Next.of(
        s.lsp(s.lsp().reveal(Optional.of(place)).popup(Optional.empty())),
        Requests.send(new EditorMessage.Open(place.file())));
  }

  /**
   * Applies {@code edit}, named {@code what}: refused whole when it asks for what cannot be done;
   * open files changed in memory, the others on disk; the shown file's caret moved with its text.
   */
  private static Next<Studio, Message> edit(Studio s, String what, Lsp.WorkspaceEdit edit) {
    var refused = Lsp.refusal(edit);
    if (refused.isPresent()) {
      return Next.of(s.notice(refused.get()));
    }
    if (edit.isEmpty()) {
      return Next.of(s.notice(what + ": nothing to change"));
    }
    var applied = CodeRules.apply(s, edit);
    Cmd<Message> cmd = Cmd.none();
    if (!applied.disk().isEmpty()) {
      cmd = Requests.ask(new EditFiles(applied.disk()), r -> new LspMessage.EditWritten(what, r));
    }
    for (var at : applied.caret().stream().toList()) {
      cmd =
          cmd.combine(
              Requests.send(
                  new FindMessage.Reveal(
                      at.getKey(), new TextRange(at.getValue(), at.getValue()))));
    }
    int places = edit.places();
    return Next.of(
        applied.studio().notice(what + ": " + places + (places == 1 ? " change" : " changes")),
        cmd);
  }

  /**
   * Does {@code action}: its edit when it has one; else, the first time ({@code resolve}), asks the
   * server to fill it in; then runs its command.
   */
  private static Next<Studio, Message> act(
      Studio s, Path file, Lsp.Action action, boolean resolve) {
    if (action.edit().isEmpty() && resolve) {
      return Next.of(
          s,
          Requests.ask(
              new ResolveAction(file, action), r -> new LspMessage.ActionResolved(file, r)));
    }
    var done = action.edit().map(e -> edit(s, action.title(), e)).orElse(Next.of(s));
    return action.command()
        ? Next.of(
            done.state(),
            done.cmd()
                .combine(
                    Requests.ask(
                        new RunAction(file, action),
                        r -> new LspMessage.ActionRan(action.title(), r))))
        : done;
  }

  /** The whole import path at {@code index} of {@code d}, in a file a server serves. */
  private static Optional<TextRange> importAt(LspState c, Tab.Doc d, int index) {
    return CodeRules.served(c, d) ? ImportPaths.at(d.name(), d.text(), index) : Optional.empty();
  }

  /**
   * A link in a card or an import's document link: a {@code file:} one opens the file; a web one
   * opens in the browser; any other is left alone.
   */
  private static Next<Studio, Message> openLink(Studio s, String target) {
    var t = target.strip();
    if (t.startsWith("http://") || t.startsWith("https://")) {
      return Next.of(s, Requests.ask(new Browse(t), ok -> new LspMessage.Dismiss()));
    }
    if (!t.startsWith("file:")) {
      return Next.of(s);
    }
    var path = t.substring("file:".length()).replaceFirst("^//", "");
    int hash = path.indexOf('#');
    var file = Path.of(hash < 0 ? path : path.substring(0, hash));
    return file.isAbsolute() ? Next.of(s, Requests.send(new EditorMessage.Open(file))) : Next.of(s);
  }

  /**
   * The folder of package {@code name} revealed in the panel: the project's own (ADR 0100), else
   * the JDK's sources' once the Java server named them, looked for off the UI thread.
   */
  private static Next<Studio, Message> revealPackage(Studio s, String name) {
    var index =
        s.quickOpen()
            .index()
            .map(i -> i.files().stream().map(f -> f.path()).toList())
            .orElse(java.util.List.of());
    var mine = JavaPackages.projectFolder(index, name);
    if (mine.isPresent()) {
      return Next.of(s, Requests.send(new PanelMessage.RevealInPanel(mine.get())));
    }
    var jdk = s.folder().facts().jdk().found();
    if (jdk.isEmpty()) {
      return Notify.show(
          s,
          Kit.Tone.INFO,
          "No folder for " + name,
          "The JDK's sources show under External Libraries once the Java server is ready.");
    }
    return Next.of(
        s,
        Requests.ask(
            new FindPackage(jdk.get().zip(), name), r -> new LspMessage.PackageFound(name, r)));
  }

  private static Next<Studio, Message> noPackage(Studio s, String name) {
    return Notify.show(
        s,
        Kit.Tone.INFO,
        "No folder for " + name,
        "Neither the project nor the JDK's sources hold the package " + name + ".");
  }
}
