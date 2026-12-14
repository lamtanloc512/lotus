package lotus.studio.application.agent;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import lotus.agent.FileChange;
import lotus.agent.Session;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.FilePreview;
import lotus.studio.domain.agent.FilePreviewMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.window.WindowMessage;

/**
 * The files open beside the chat in the Agent view's right-hand panel (ADR 0140): opening one opens
 * the panel and reads the file off the UI thread ({@link ReadPreview}), with the lines the session
 * changed; showing, closing and switching a tab between its text and its diff. Outside the Agent
 * view, opening a file opens it in the editor, as a chip did before. A read that comes back for a
 * session closed since, or a file closed since, changes nothing.
 */
@Singleton
public final class FilePreviewHandler implements Handler<FilePreviewMessage> {

  @Override
  public Class<FilePreviewMessage> owns() {
    return FilePreviewMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ReadPreview.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, FilePreviewMessage msg) {
    var a = s.agent();
    var id = a.session().id();
    var open = a.preview();
    return switch (msg) {
      case FilePreviewMessage.Open(var path, var mode) -> open(s, path, mode);
      case FilePreviewMessage.Read(var session, var path, var read) ->
          Next.of(
              a.find(session).isEmpty()
                  ? s
                  : change(
                      s,
                      session,
                      a.previews()
                          .of(session)
                          .read(
                              path,
                              read.fold(r -> (FilePreview.Body) r, FilePreview.Failed::new))));
      case FilePreviewMessage.Show(var path) -> Next.of(change(s, id, open.show(path)));
      case FilePreviewMessage.Close(var path) -> Next.of(change(s, id, open.close(path)));
      case FilePreviewMessage.CloseShown() -> Next.of(change(s, id, open.closeShown()));
      case FilePreviewMessage.Mode(var path, var mode) ->
          Next.of(change(s, id, open.mode(path, mode)));
      case FilePreviewMessage.Edit(var path) ->
          Next.of(
              s,
              Cmd.batch(
                  Requests.send(new WindowMessage.ShowEditor()),
                  Requests.send(new EditorMessage.Open(file(s.folder().root(), path)))));
    };
  }

  /**
   * {@code path} opened beside the shown session's chat, the panel opened and the file read; in the
   * editor when the Agent view is not shown.
   */
  private static Next<Studio, Message> open(Studio s, String path, FilePreview.Mode mode) {
    var root = s.folder().root();
    if (!s.agent().view()) {
      return Next.of(s, Requests.send(new EditorMessage.Open(file(root, path))));
    }
    var a = s.agent();
    var session = a.session();
    var key = FilePreview.key(root, path);
    var opened = a.preview().open(key, mode);
    var next = s.agent(a.previews(a.previews().with(session.id(), opened)).right(true));
    return Next.of(next, read(session, root, key));
  }

  /**
   * A command reading the file open under {@code key} in session {@code session}, with the text the
   * session started it from when it changed it.
   */
  public static Cmd<Message> read(Session session, Optional<Path> root, String key) {
    var before = FilePreview.change(session, root, key).map(FileChange::before);
    var id = session.id();
    return Requests.ask(
        new ReadPreview(file(root, key), before), r -> new FilePreviewMessage.Read(id, key, r));
  }

  private static Path file(Optional<Path> root, String path) {
    return root.map(r -> r.resolve(path).normalize()).orElse(Path.of(path));
  }

  private static Studio change(Studio s, String session, FilePreview p) {
    var a = s.agent();
    return s.agent(a.previews(a.previews().with(session, p)));
  }
}
