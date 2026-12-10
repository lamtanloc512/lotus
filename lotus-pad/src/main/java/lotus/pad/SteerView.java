package lotus.pad;

import java.nio.file.Path;
import lotus.agent.Session;
import lotus.api.Align;
import lotus.api.Insets;
import lotus.api.Node;
import lotus.kit.ChatLook;
import lotus.kit.Icons;
import lotus.kit.Kit;
import lotus.kit.Type;

/**
 * A request the user sent into a running turn ({@link Session.Steer}), drawn as the user's request.
 * Until the model has read it, a quiet line under it says it goes at the next step. Pure view.
 */
final class SteerView {

  private SteerView() {}

  /** What the line under a steer the model has not read yet says. */
  static final String WAITING = "Sending at the next step";

  /**
   * Steer {@code steer} in the transcript, the pictures it mentions in it as a request shows them.
   */
  static Node<Pad.Msg> steer(Session.Steer steer, Path root, Kit<Pad.Msg> k) {
    var ui = k.ui();
    var t = k.theme();
    var bubble =
        ui.row(
            ui.spacer(),
            HarnessView.said(steer.text(), root, k)
                .padding(Insets.symmetric(10, 16))
                .radius(20)
                .background(ChatLook.of(t).bubble())
                .maxWidth(HarnessView.COLUMN * 2 / 3));
    if (steer.delivered()) {
      return bubble;
    }
    var note =
        ui.row(
                ui.spacer(),
                k.pulse(k.icon(Icons.HISTORY, 12).color(t.mutedForeground())),
                k.text(WAITING, Type.XS).color(t.mutedForeground()).noWrap())
            .gap(t.space(1.5f))
            .align(Align.CENTER);
    return ui.column(bubble, note).gap(t.space(1));
  }
}
