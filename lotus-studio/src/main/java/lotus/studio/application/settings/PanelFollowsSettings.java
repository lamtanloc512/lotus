package lotus.studio.application.settings;

import jakarta.inject.Singleton;
import lotus.api.Next;
import lotus.studio.application.Reaction;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.domain.settings.SettingsMessage;

/**
 * The folder panel's options are settings: Compact Packages and Show node_modules picked in the
 * panel's menu are written to the settings, and the panel always shows as the settings say, also
 * after a folder opens.
 *
 * <p>Laws: after any message the panel's options are the settings'; a message that changes neither
 * leaves the answer as it was.
 */
@Singleton
public final class PanelFollowsSettings implements Reaction {

  @Override
  public int priority() {
    return 410;
  }

  @Override
  public Next<Studio, Message> react(Studio before, Message msg, Next<Studio, Message> next) {
    var s = next.state();
    var panel = s.folder().panel();
    var settings = s.settings();
    if (msg instanceof PanelMessage.SetCompact(var on) && settings.compactPackages() != on) {
      return Next.of(
          s,
          next.cmd()
              .combine(
                  Requests.send(
                      new SettingsMessage.Set("project_panel.compact_packages", "" + on))));
    }
    if (msg instanceof PanelMessage.SetNodeModules(var on) && settings.nodeModules() != on) {
      return Next.of(
          s,
          next.cmd()
              .combine(
                  Requests.send(
                      new SettingsMessage.Set("project_panel.show_node_modules", "" + on))));
    }
    if (panel.compact() == settings.compactPackages()
        && panel.nodeModules() == settings.nodeModules()) {
      return next;
    }
    var shown = panel.compact(settings.compactPackages()).nodeModules(settings.nodeModules());
    return Next.of(s.folder(s.folder().panel(shown)), next.cmd());
  }
}
