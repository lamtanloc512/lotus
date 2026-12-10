package lotus.studio.ui.toasts;

import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import lotus.api.Node;
import lotus.kit.Kit;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.toasts.ToastsMessage;

/**
 * The notifications, stacked in the bottom-right corner over everything, newest at the bottom; each
 * a card with its close button and its own button when it has one. Pure view.
 */
public final class ToastsView {

  private ToastsView() {}

  /** The notifications as a layer, if any show. */
  public static Optional<Node<Message>> layer(Studio s, Kit<Message> k) {
    var shown = s.toasts().shown();
    if (shown.isEmpty()) {
      return Optional.empty();
    }
    var cards = new ArrayList<Node.Keyed<Message>>();
    for (var t : shown) {
      cards.add(
          k.toast(
                  t.tone(),
                  t.title(),
                  t.message(),
                  t.action()
                      .map(a ->
                          Map.entry(
                              a.label(), (Message) new ToastsMessage.Act(t.id(), a.message()))),
                  new ToastsMessage.Close(t.id()))
              .key(t.id()));
    }
    return Optional.of(k.toasts(cards));
  }
}
