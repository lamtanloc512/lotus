package lotus.studio.application.editor;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.editor.Tab;

/**
 * The editor: tabs opened, shown, edited, saved and closed ({@link EditorRules}), and the I/O it
 * asks: a file read when it is opened, written when it is saved. Closing a file with unsaved edits
 * asks first.
 */
@Singleton
public final class EditorHandler implements Handler<EditorMessage> {

  @Override
  public Class<EditorMessage> owns() {
    return EditorMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadFile.class, WriteFile.class);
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
              c -> Next.of(s.editors(EditorRules.opened(e, file, c))),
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
      case EditorMessage.Close(var file) -> close(s, file);
      case EditorMessage.CloseShown() ->
          e.shown().map(file -> close(s, file)).orElseGet(() -> Next.of(s));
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
    if (!(tab instanceof Tab.Doc d) || (!d.dirty() && !thenClose)) {
      return Next.of(s);
    }
    var file = d.file();
    return Next.of(
        s,
        Requests.ask(
            new WriteFile(file, d.text(), d.eol(), d.charset()),
            r -> new EditorMessage.Written(file, r, thenClose)));
  }
}
