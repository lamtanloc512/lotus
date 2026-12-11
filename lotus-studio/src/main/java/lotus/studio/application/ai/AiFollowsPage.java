package lotus.studio.application.ai;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.Model;
import lotus.studio.domain.ai.AiMessage;
import lotus.studio.domain.settings.Setting;

/**
 * The AI section asks how the provider the settings name stands whenever it comes into view: when
 * the section is opened, and when another provider is chosen while it shows. So a sign-in finished
 * in a terminal, or a program installed since, shows the next time the section is looked at.
 *
 * <p>Laws: a message that leaves the section shut, or shown on the same provider, asks nothing; a
 * provider already being asked about is not asked again.
 */
@Singleton
public final class AiFollowsPage implements Reaction {

  @Override
  public int priority() {
    return 435;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var after = next.state();
    if (!shown(after)) {
      return next;
    }
    var p = Model.of(after.settings()).provider();
    boolean came = !shown(before) || Model.of(before.settings()).provider() != p;
    boolean asking = after.settingsPage().orElseThrow().ai().asking().contains(p);
    if (!came || asking) {
      return next;
    }
    return Next.of(after, next.cmd().combine(Requests.send(new AiMessage.Check(p))));
  }

  /** Whether the Settings page shows its AI section. */
  private static boolean shown(Studio s) {
    return s.settingsPage()
        .filter(p -> !p.searching() && p.section() == Setting.Section.MODEL)
        .isPresent();
  }
}
