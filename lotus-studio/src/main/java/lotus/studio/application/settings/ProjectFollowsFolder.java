package lotus.studio.application.settings;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * A project's settings follow the open folder: when another folder opens, the settings the last
 * one set are dropped at once, and the new one's {@code .lotuspad/settings.json} is read and
 * followed ({@link FollowProject}); with no folder, none is followed.
 *
 * <p>Law: a message that leaves the folder as it was leaves the answer as it was.
 */
@Singleton
public final class ProjectFollowsFolder implements Reaction {

  @Override
  public int priority() {
    return 1100;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var now = next.state().folder().root();
    if (before.folder().root().equals(now)) {
      return next;
    }
    return Next.of(
        next.state().project(Layer.EMPTY),
        next.cmd()
            .combine(
                Requests.ask(
                    new FollowProject(now),
                    r -> new SettingsMessage.ProjectRead(now, r.fold(t -> t, e -> ""), false))));
  }
}
