package lotus.studio.application.quickopen;

import jakarta.inject.Singleton;
import java.nio.file.Path;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.quickopen.FileIndex;
import lotus.studio.domain.quickopen.QuickOpenMessage;
import lotus.studio.domain.quickopen.QuickOpenRules;

/**
 * Go to File: the field, its rows and its choice ({@link QuickOpenRules}), and the open folder's
 * index, walked ({@link IndexFolder}) when it is refreshed or the field opens. A file chosen is
 * opened by sending the editor {@link EditorMessage.Open}.
 */
@Singleton
public final class QuickOpenHandler implements Handler<QuickOpenMessage> {

  @Override
  public Class<QuickOpenMessage> owns() {
    return QuickOpenMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(IndexFolder.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, QuickOpenMessage msg) {
    return switch (msg) {
      case QuickOpenMessage.Show() ->
          s.quickOpen().finder().isPresent()
              ? Next.of(s)
              : Next.of(QuickOpenRules.show(s), index(s));
      case QuickOpenMessage.Typed(var text) -> Next.of(QuickOpenRules.typed(s, text));
      case QuickOpenMessage.Move(var delta) -> Next.of(QuickOpenRules.move(s, delta));
      case QuickOpenMessage.Pick(var file) -> open(s, file);
      case QuickOpenMessage.Confirm() ->
          QuickOpenRules.chosen(s).map(file -> open(s, file)).orElseGet(() -> Next.of(s));
      case QuickOpenMessage.Close() -> Next.of(QuickOpenRules.close(s));
      case QuickOpenMessage.Refresh() -> Next.of(QuickOpenRules.forget(s), index(s));
      case QuickOpenMessage.Indexed(var root, var limit, var files) ->
          Next.of(
              files.fold(
                  list -> QuickOpenRules.indexed(s, root, list, limit),
                  e -> s.notice("Could not list the folder's files: " + e)));
    };
  }

  private static Next<Studio, Message> open(Studio s, Path file) {
    return s.quickOpen().finder().isEmpty()
        ? Next.of(s)
        : Next.of(
            QuickOpenRules.close(s),
            Requests.send(
                s.inUse().options().bool("preview_tabs.enable_preview_from_file_finder")
                    ? new EditorMessage.Preview(file)
                    : new EditorMessage.Open(file)));
  }

  private static Cmd<Message> index(Studio s) {
    return s.folder()
        .root()
        .map(root ->
            Requests.ask(
                new IndexFolder(root, FileIndex.LIMIT),
                r -> (Message) new QuickOpenMessage.Indexed(root, FileIndex.LIMIT, r)))
        .orElse(Cmd.none());
  }
}
