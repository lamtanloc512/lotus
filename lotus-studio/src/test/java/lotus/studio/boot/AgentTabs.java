package lotus.studio.boot;

import java.nio.file.Path;
import java.util.Optional;
import lotus.agent.SavedSession;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.agent.HeaderMessage;
import lotus.studio.domain.agent.SessionHeader;
import lotus.studio.domain.agent.TrajectoryFixtures;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.WindowMessage;

/**
 * Studio as the Trajectory and Statistics tests start it: on a folder, in the Agent view at 1920 by
 * 1080, with a session read back as the one shown and one of its tabs shown.
 */
final class AgentTabs {

  private AgentTabs() {}

  /** {@code program} on {@code root} showing {@code session} in tab {@code tab}. */
  static Headless<Studio, Message> launch(
      Program<Studio, Message> program, Path root, Session session, SessionHeader.Tab tab) {
    return launch(program, root, session, tab, TextMeasurer.monospace());
  }

  /**
   * {@code program} on {@code root} showing {@code session} in tab {@code tab}, measured by {@code
   * text}.
   */
  static Headless<Studio, Message> launch(
      Program<Studio, Message> program,
      Path root,
      Session session,
      SessionHeader.Tab tab,
      TextMeasurer text) {
    var app =
        Headless.start(program, Size.of(1920, 1080), text, Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(root))
            .settle()
            .send(new WindowMessage.ShowAgent())
            .settle();
    var id = app.state().agent().session().id();
    var saved = new SavedSession(TrajectoryFixtures.withId(session, id), root.toString(), 0);
    return app.send(new AgentMessage.Loaded(Optional.of(root), id, Result.ok(saved)))
        .settle()
        .send(new HeaderMessage.ShowTab(id, tab))
        .settle();
  }
}
