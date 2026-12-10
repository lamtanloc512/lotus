package lotus.studio.application.markdown;

import jakarta.inject.Singleton;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.markdown.PreviewMessage;
import lotus.studio.domain.markdown.PreviewRules;

/**
 * The Markdown preview: opened beside the editor on the shown Markdown file, closed, and its links
 * followed ({@link PreviewRules#link}): a web page in the browser, a file in the editor.
 */
@Singleton
public final class PreviewHandler implements Handler<PreviewMessage> {

  @Override
  public Class<PreviewMessage> owns() {
    return PreviewMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(Browse.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, PreviewMessage msg) {
    return switch (msg) {
      case PreviewMessage.Open() -> Next.of(PreviewRules.open(s));
      case PreviewMessage.Close() -> Next.of(PreviewRules.close(s));
      case PreviewMessage.Follow(var folder, var target) ->
          switch (PreviewRules.link(folder, target)) {
            case PreviewRules.Link.Web(var address) ->
                Next.of(
                    s,
                    Requests.ask(new Browse(address), r -> new PreviewMessage.Browsed(address, r)));
            case PreviewRules.Link.File(var file) ->
                Next.of(s, Requests.send(new EditorMessage.Open(file)));
            case PreviewRules.Link.Nowhere() -> Next.of(s);
          };
      case PreviewMessage.Browsed(var address, var opened) ->
          Next.of(
              opened.fold(
                  ok -> s, e -> s.notice("Could not open " + address + " in the browser: " + e)));
    };
  }
}
