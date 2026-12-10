package lotus.studio.application.theme;

import jakarta.inject.Singleton;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.settings.SaveSettings;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.theme.Picker;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;
import lotus.studio.domain.theme.ThemeRules;

/**
 * Select Color Theme: what each of its messages does to the state ({@link ThemeRules}), and the I/O
 * it asks: the themes folder listed when it opens, the settings saved when a theme is kept, a theme
 * file read when its look is not known yet.
 */
@Singleton
public final class ThemeHandler implements Handler<ThemeMessage> {

  @Override
  public Class<ThemeMessage> owns() {
    return ThemeMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(ListThemes.class, ReadTheme.class, SaveSettings.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, ThemeMessage msg) {
    return switch (msg) {
      case ThemeMessage.Show() ->
          s.picker().isPresent()
              ? Next.of(s)
              : Next.of(
                  ThemeRules.open(s), Requests.ask(new ListThemes(), ThemeMessage.Listed::new));
      case ThemeMessage.Listed(var read) ->
          Next.of(read.fold(shelf -> ThemeRules.listed(s, shelf), e -> s));
      case ThemeMessage.Typed(var text) -> Next.of(ThemeRules.typed(s, text));
      case ThemeMessage.Move(var delta) -> Next.of(ThemeRules.move(s, delta));
      case ThemeMessage.Pick(var choice) ->
          ThemeRules.item(s, choice).map(i -> keep(s, i)).orElseGet(() -> Next.of(s));
      case ThemeMessage.Confirm() ->
          ThemeRules.chosen(s)
              .map(i -> keep(s, i))
              .orElseGet(() -> Next.of(s.picker(Optional.empty())));
      case ThemeMessage.Close() -> Next.of(ThemeRules.close(s));
      case ThemeMessage.Read(var choice, var look) ->
          Next.of(
              !choice.equals(s.settings().theme())
                  ? s
                  : look.fold(
                      l -> s.imported(Optional.of(l)),
                      e -> s.notice("Could not read the theme: " + e)));
      case ThemeMessage.Saved(var saved) ->
          Next.of(saved.fold(ok -> s, e -> s.notice("Could not save the settings: " + e)));
    };
  }

  private static Next<Studio, Message> keep(Studio s, Picker.Item item) {
    var kept = ThemeRules.keep(s, item);
    Cmd<Message> save = Requests.ask(new SaveSettings(kept.settings()), ThemeMessage.Saved::new);
    if (ThemeRules.needsReading(item) && item.choice() instanceof ThemeChoice.Imported(var file)) {
      var choice = item.choice();
      return Next.of(
          kept,
          save.combine(Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(choice, r))));
    }
    return Next.of(kept, save);
  }
}
