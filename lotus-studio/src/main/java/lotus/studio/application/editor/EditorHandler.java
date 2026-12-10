package lotus.studio.application.editor;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.api.Rope;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.Contents;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.OnDisk;
import lotus.studio.domain.editor.Tab;
import lotus.studio.domain.encoding.Encodings;
import lotus.studio.domain.save.SaveRules;
import lotus.studio.domain.workspace.WorkspaceMessage;

/**
 * The editor: tabs opened, shown, edited, saved and closed ({@link EditorRules}), and the I/O it
 * asks: a file read when it is opened, written when it is saved. Closing a file with unsaved edits
 * asks first. A file changed on disk is read again ({@link EditorRules#reread}): a tab without
 * edits takes it, a tab with edits asks whether to reload or keep them, a gone file's tab keeps its
 * text and saving writes it again, or closes when Close tabs of deleted files is on and it holds no
 * edits. Closing a tab with none open quits when Closing with no tabs open says so. A file renamed
 * in the folder panel keeps its tab, which is read again at its new place.
 *
 * <p>A save reads the file's {@code .editorconfig}, has it formatted when Format on save is on
 * ({@link FormatText}), makes the fixes the settings and the {@code .editorconfig} ask ({@link
 * SaveRules#prepared}) and writes it; an autosave writes the text as it is. A file opened takes the
 * indent and line break its {@code .editorconfig} names.
 */
@Singleton
public final class EditorHandler implements Handler<EditorMessage> {

  @Override
  public Class<EditorMessage> owns() {
    return EditorMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        ReadFile.class,
        WriteFile.class,
        RereadFile.class,
        ReadEditorConfig.class,
        FormatText.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, EditorMessage msg) {
    var e = s.editors();
    return switch (msg) {
      case EditorMessage.Open(var file) ->
          e.tab(file).isPresent()
              ? Next.of(s.editors(EditorRules.show(e, file)))
              : Next.of(s, Requests.ask(new ReadFile(file), r -> new EditorMessage.Read(file, r)));
      case EditorMessage.Read(var file, var contents) ->
          contents.fold(
              c ->
                  c instanceof Contents.Text && e.tab(file).isEmpty()
                      ? Next.of(
                          s.editors(EditorRules.opened(e, file, c)),
                          Requests.ask(
                              new ReadEditorConfig(file), r -> new EditorMessage.Shaped(file, r)))
                      : Next.of(s.editors(EditorRules.opened(e, file, c))),
              err -> Next.of(s.notice("Could not open " + file.getFileName() + ": " + err)));
      case EditorMessage.Show(var file) -> Next.of(s.editors(EditorRules.show(e, file)));
      case EditorMessage.Edit(var file, var change) ->
          Next.of(s.editors(EditorRules.edited(e, file, change.after())));
      case EditorMessage.Caret(var file, var at) ->
          Next.of(s.editors(EditorRules.caret(e, file, at)));
      case EditorMessage.Save() ->
          e.current().map(t -> save(s, t, false)).orElseGet(() -> Next.of(s));
      case EditorMessage.Written(var file, var written, var thenClose) ->
          written.fold(
              text -> {
                var saved = EditorRules.saved(e, file, text);
                return Next.of(s.editors(thenClose ? EditorRules.close(saved, file) : saved));
              },
              err -> Next.of(s.notice("Could not save " + file.getFileName() + ": " + err)));
      case EditorMessage.DiskChanged(var files) -> {
        Cmd<Message> reads = Cmd.none();
        for (var file : files) {
          if (e.tab(file).orElse(null) instanceof Tab.Doc d) {
            var charset = Optional.of(d.charset()).filter(c -> !c.equals(Encodings.UTF_8));
            reads =
                reads.combine(
                    Requests.ask(
                        new RereadFile(file, charset), r -> new EditorMessage.Reread(file, r)));
          }
        }
        yield Next.of(s, reads);
      }
      case EditorMessage.Reread(var file, var contents) ->
          Next.of(
              contents.fold(
                  now ->
                      now.isEmpty()
                              && s.settings().closing().closeOnDelete()
                              && e.tab(file).filter(t -> !t.dirty()).isPresent()
                          ? s.editors(EditorRules.close(e, file))
                          : s.editors(EditorRules.reread(e, file, now)),
                  err -> s));
      case EditorMessage.Resolve(var file, var choice) ->
          Next.of(s.editors(EditorRules.resolve(e, file, choice)));
      case EditorMessage.Moved(var from, var to) -> {
        var moved = EditorRules.moved(e, from, to);
        var files = new HashSet<Path>();
        for (var t : moved.tabs()) {
          if (t.file().startsWith(to) && t instanceof Tab.Doc) {
            files.add(t.file());
          }
        }
        yield files.isEmpty()
            ? Next.of(s.editors(moved))
            : Next.of(s.editors(moved), Requests.send(new EditorMessage.DiskChanged(files)));
      }
      case EditorMessage.Shaped(var file, var config) ->
          Next.of(
              config.fold(
                  c -> s.editors(EditorRules.doc(e, file, d -> SaveRules.shaped(d, c))), err -> s));
      case EditorMessage.Configured(var file, var config, var thenClose) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d
              ? s.settings().saving().format()
                  ? Next.of(
                      s,
                      Requests.ask(
                          new FormatText(file, d.text(), d.indent()),
                          r -> new EditorMessage.Formatted(file, d.text(), config, thenClose, r)))
                  : write(s, d, config, thenClose)
              : Next.of(s);
      case EditorMessage.Formatted(
              var file,
              var before,
              var config,
              var thenClose,
              var formatted) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d
              ? write(
                  s,
                  formatted
                      .fold(f -> f, err -> Optional.<Rope>empty())
                      .filter(f -> d.text().equals(before))
                      .map(d::text)
                      .orElse(d),
                  config,
                  thenClose)
              : Next.of(s);
      case EditorMessage.Autosave(var file, var text) ->
          e.tab(file).orElse(null) instanceof Tab.Doc d && d.dirty() && d.text().equals(text)
              ? Next.of(
                  s,
                  Requests.ask(
                      new WriteFile(file, d.text(), d.eol(), d.charset()),
                      r -> new EditorMessage.Written(file, r, false)))
              : Next.of(s);
      case EditorMessage.Close(var file) -> close(s, file);
      case EditorMessage.CloseShown() ->
          e.shown()
              .map(file -> close(s, file))
              .orElseGet(() ->
                  e.tabs().isEmpty() && s.settings().closing().closesWindow(s.commands().platform())
                      ? Next.of(s, Requests.send(new WorkspaceMessage.Quit()))
                      : Next.of(s));
      case EditorMessage.Answer(var choice) ->
          e.asking()
              .flatMap(e::tab)
              .map(t ->
                  switch (choice) {
                    case SAVE -> save(s.editors(EditorRules.answered(e)), t, true);
                    case DISCARD ->
                        Next.<Studio, Message>of(s.editors(EditorRules.close(e, t.file())));
                    case CANCEL -> Next.<Studio, Message>of(s.editors(EditorRules.answered(e)));
                  })
              .orElseGet(() -> Next.of(s));
    };
  }

  private static Next<Studio, Message> close(Studio s, Path file) {
    var e = s.editors();
    return e.tab(file).map(Tab::dirty).orElse(false)
        ? Next.of(s.editors(EditorRules.ask(e, file)))
        : Next.of(s.editors(EditorRules.close(e, file)));
  }

  private static Next<Studio, Message> save(Studio s, Tab tab, boolean thenClose) {
    if (!(tab instanceof Tab.Doc d)
        || (!d.dirty() && !thenClose && !(d.onDisk() instanceof OnDisk.Gone))) {
      return Next.of(s);
    }
    var file = d.file();
    return Next.of(
        s,
        Requests.ask(
            new ReadEditorConfig(file),
            r -> new EditorMessage.Configured(file, r.fold(c -> c, err -> Map.of()), thenClose)));
  }

  /**
   * The last step of a save: {@code d} with the fixes the settings and {@code config} ask (shown in
   * its tab), written.
   */
  private static Next<Studio, Message> write(
      Studio s, Tab.Doc d, Map<String, String> config, boolean thenClose) {
    var ready = SaveRules.prepared(d, s.settings().saving(), config);
    var file = ready.file();
    var shown = ready == d ? s : s.editors(EditorRules.doc(s.editors(), file, x -> ready));
    return Next.of(
        shown,
        Requests.ask(
            new WriteFile(file, ready.text(), ready.eol(), ready.charset()),
            r -> new EditorMessage.Written(file, r, thenClose)));
  }
}
