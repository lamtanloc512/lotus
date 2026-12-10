package lotus.studio.application.settings;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;

/**
 * The Settings page: opened and closed, a section picked, a search typed, and a setting set ({@link
 * SettingsCatalog#set}), which applies at once and is written for the next launch. A value no
 * setting allows changes nothing and writes nothing.
 */
@Singleton
public final class SettingsHandler implements Handler<SettingsMessage> {

  @Override
  public Class<SettingsMessage> owns() {
    return SettingsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(SaveSettings.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, SettingsMessage msg) {
    var page = s.settingsPage();
    return switch (msg) {
      case SettingsMessage.Show() ->
          Next.of(s.settingsPage(Optional.of(page.orElse(SettingsPage.OPENED))));
      case SettingsMessage.Close() -> Next.of(s.settingsPage(Optional.empty()));
      case SettingsMessage.Pick(var section) ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(new SettingsPage(section, ""))));
      case SettingsMessage.Search(var query) ->
          Next.of(
              page.isEmpty()
                  ? s
                  : s.settingsPage(Optional.of(new SettingsPage(page.get().section(), query))));
      case SettingsMessage.Set(var key, var value) -> {
        var next = SettingsCatalog.set(s.settings(), key, value);
        yield next.equals(s.settings())
            ? Next.of(s)
            : Next.of(
                s.settings(next), Requests.ask(new SaveSettings(next), SettingsMessage.Saved::new));
      }
      case SettingsMessage.Saved(var saved) ->
          Next.of(saved.fold(ok -> s, e -> s.notice("Could not save the settings: " + e)));
    };
  }
}
