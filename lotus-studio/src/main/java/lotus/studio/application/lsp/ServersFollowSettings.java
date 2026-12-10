package lotus.studio.application.lsp;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.lsp.ServersMessage;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.SettingsPage;

/**
 * The Language servers page looks at what is installed each time it comes into view: the Settings
 * page opening on Languages &amp; Tools, or that section picked.
 *
 * <p>Law: a message after which the section shows, when it did not before, asks for one look; any
 * other leaves the answer as it was.
 */
@Singleton
public final class ServersFollowSettings implements Reaction {

  @Override
  public int priority() {
    return 1580;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    if (shown(next.state()) && !shown(before)) {
      return Next.of(next.state(), next.cmd().combine(Requests.send(new ServersMessage.Scan())));
    }
    return next;
  }

  private static boolean shown(Studio s) {
    return s.settingsPage()
        .filter(p -> !p.searching())
        .map(SettingsPage::section)
        .filter(x -> x == Setting.Section.SERVERS)
        .isPresent();
  }
}
