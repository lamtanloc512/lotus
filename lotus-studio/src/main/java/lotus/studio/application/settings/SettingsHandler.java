package lotus.studio.application.settings;

import jakarta.inject.Singleton;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Next;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.theme.ThemeChoice;
import lotus.studio.domain.theme.ThemeMessage;

/**
 * The Settings page: opened and closed, a section picked, a search typed, and a setting set ({@link
 * SettingsCatalog#set}), which applies at once and is written for the next launch. A value no
 * setting allows changes nothing and writes nothing. The settings files open in an editor; the
 * user's {@code settings.json}, changed there, sets every setting ({@link SettingsJson#apply}).
 * Reset all asks first, then puts every setting back to its default, the look and folder kept. The
 * open folder's {@code .lotuspad/settings.json}, read as the folder opens and again whenever it
 * changes, sets the settings kept per project over the user's ({@link Layer}); a file read for a
 * folder no longer open changes nothing.
 */
@Singleton
public final class SettingsHandler implements Handler<SettingsMessage> {

  @Override
  public Class<SettingsMessage> owns() {
    return SettingsMessage.class;
  }

  @Override
  public Set<Class<? extends Request<?>>> asks() {
    return Set.of(
        SaveSettings.class,
        OpenSettingsFile.class,
        OpenProjectSettings.class,
        WriteDefaults.class,
        ReadTheme.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, SettingsMessage msg) {
    var page = s.settingsPage();
    return switch (msg) {
      case SettingsMessage.Show() ->
          Next.of(s.settingsPage(Optional.of(page.orElse(SettingsPage.OPENED))));
      case SettingsMessage.ShowAt(var section) ->
          Next.of(s.settingsPage(Optional.of(new SettingsPage(section, ""))));
      case SettingsMessage.Close() -> Next.of(s.settingsPage(Optional.empty()));
      case SettingsMessage.Pick(var section) ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(new SettingsPage(section, ""))));
      case SettingsMessage.Search(var query) ->
          Next.of(
              page.isEmpty()
                  ? s
                  : s.settingsPage(Optional.of(new SettingsPage(page.get().section(), query))));
      case SettingsMessage.Set(var key, var value) ->
          keep(s, SettingsCatalog.set(s.settings(), key, value));
      case SettingsMessage.Zoom(var step) -> {
        var viewing = s.settings().viewing().zoomed(step);
        var kept = keep(s, s.settings().viewing(viewing));
        yield Next.of(kept.state().notice("Code size " + viewing.codeSize()), kept.cmd());
      }
      case SettingsMessage.Saved(var saved) ->
          Next.of(saved.fold(ok -> s, e -> s.notice("Could not save the settings: " + e)));
      case SettingsMessage.EditUser() ->
          Next.of(
              s,
              Requests.ask(
                  new OpenSettingsFile(SettingsJson.print(s.settings())),
                  SettingsMessage.Ready::new));
      case SettingsMessage.EditProject() ->
          s.folder()
              .root()
              .map(root ->
                  Next.<Studio, Message>of(
                      s, Requests.ask(new OpenProjectSettings(root), SettingsMessage.Ready::new)))
              .orElseGet(() ->
                  Next.of(
                      s.notice("Open a folder first: a project's settings belong to its folder")));
      case SettingsMessage.ProjectRead(var root, var text, var edited) -> {
        if (!s.folder().root().equals(root)) {
          yield Next.of(s);
        }
        var read = SettingsJson.read(text);
        var layered = s.project(Layer.project(read));
        yield Next.of(
            !edited
                ? layered
                : layered.notice(
                    read.problems().isEmpty()
                        ? "This project's settings are in use"
                        : problems(read.problems())));
      }
      case SettingsMessage.ShowDefaults() ->
          Next.of(
              s,
              Requests.ask(new WriteDefaults(SettingsJson.defaults()), SettingsMessage.Ready::new));
      case SettingsMessage.Ready(var file) ->
          file.fold(
              f ->
                  Next.<Studio, Message>of(
                      s.settingsPage(Optional.empty()), Requests.send(new EditorMessage.Open(f))),
              e -> Next.of(s.notice("Could not open the settings file: " + e)));
      case SettingsMessage.AskReset() ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().resetting(true))));
      case SettingsMessage.Reset(var reset) -> {
        var asked = page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().resetting(false)));
        yield reset ? keep(asked, reset(s.settings())) : Next.of(asked);
      }
      case SettingsMessage.Edited(var text) -> {
        var read = SettingsJson.read(text);
        var settings = SettingsJson.apply(s.settings(), read);
        var next = keep(s, settings);
        var theme = settings.theme();
        var cmd =
            !theme.equals(s.settings().theme()) && theme instanceof ThemeChoice.Imported(var file)
                ? next.cmd()
                    .combine(
                        Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(theme, r)))
                : next.cmd();
        yield Next.of(
            next.state()
                .notice(
                    read.problems().isEmpty()
                        ? "Your settings.json is in use"
                        : problems(read.problems())),
            cmd);
      }
    };
  }

  private static String problems(List<String> problems) {
    return (problems.size() == 1
            ? "1 problem in the settings: "
            : problems.size() + " problems in the settings: ")
        + String.join(" ", problems);
  }

  /** {@code s} with every setting of the page at its default. */
  static Settings reset(Settings s) {
    var next = s;
    for (var x : SettingsCatalog.ALL) {
      next = x.set(next, x.fallback());
    }
    return next;
  }

  private static Next<Studio, Message> keep(Studio s, Settings next) {
    return next.equals(s.settings())
        ? Next.of(s)
        : Next.of(
            s.settings(next), Requests.ask(new SaveSettings(next), SettingsMessage.Saved::new));
  }
}
