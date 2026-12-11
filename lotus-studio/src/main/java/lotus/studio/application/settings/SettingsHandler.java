package lotus.studio.application.settings;

import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lotus.api.Cmd;
import lotus.api.Next;
import lotus.kit.Kit;
import lotus.studio.application.Handler;
import lotus.studio.application.Request;
import lotus.studio.application.Requests;
import lotus.studio.application.extensions.ChooseExtension;
import lotus.studio.application.extensions.InstallExtension;
import lotus.studio.application.extensions.InstallListing;
import lotus.studio.application.extensions.ListExtensions;
import lotus.studio.application.extensions.SearchGallery;
import lotus.studio.application.extensions.UninstallExtension;
import lotus.studio.application.theme.ListThemes;
import lotus.studio.application.theme.ReadTheme;
import lotus.studio.application.toasts.Notify;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.extensions.Installed;
import lotus.studio.domain.settings.Layer;
import lotus.studio.domain.settings.Setting;
import lotus.studio.domain.settings.Settings;
import lotus.studio.domain.settings.SettingsCatalog;
import lotus.studio.domain.settings.SettingsJson;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.domain.settings.SettingsPage;
import lotus.studio.domain.setup.SetupMessage;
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
        ReadTheme.class,
        ListFonts.class,
        ListThemes.class,
        ListExtensions.class,
        ChooseThemeFile.class,
        ChooseExtension.class,
        InstallExtension.class,
        UninstallExtension.class,
        SearchGallery.class,
        InstallListing.class);
  }

  @Override
  public Next<Studio, Message> update(Studio s, SettingsMessage msg) {
    var page = s.settingsPage();
    return switch (msg) {
      case SettingsMessage.Show() ->
          page.isPresent()
              ? Next.of(s)
              : Next.of(s.settingsPage(Optional.of(SettingsPage.OPENED)), lists());
      case SettingsMessage.ShowAt(var section) ->
          page.isPresent()
              ? Next.of(
                  s.settingsPage(Optional.of(page.get().section(section))), maybeSetup(section))
              : Next.of(
                  s.settingsPage(Optional.of(new SettingsPage(section, ""))),
                  lists().combine(maybeSetup(section)));
      case SettingsMessage.Close() -> Next.of(s.settingsPage(Optional.empty()));
      case SettingsMessage.Pick(var section) -> {
        if (page.isEmpty()) {
          yield Next.of(s);
        }
        boolean changed = page.get().section() != section;
        yield Next.of(
            s.settingsPage(Optional.of(page.get().section(section))),
            changed ? maybeSetup(section) : Cmd.none());
      }
      case SettingsMessage.Search(var query) ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().query(query))));
      case SettingsMessage.Set(var key, var value) -> {
        var here = page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().typed(key, null)));
        yield keep(here, SettingsCatalog.set(s.settings(), key, value));
      }
      case SettingsMessage.Typed(var key, var text) ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().typed(key, text))));
      case SettingsMessage.Commit(var key) -> {
        var text = page.map(p -> p.drafts().get(key));
        if (text.isEmpty()) {
          yield Next.of(s);
        }
        var cleared = s.settingsPage(Optional.of(page.get().typed(key, null)));
        yield keep(cleared, SettingsCatalog.set(s.settings(), key, text.get()));
      }
      case SettingsMessage.FontsListed(var families) ->
          Next.of(page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().fonts(families))));
      case SettingsMessage.ThemesListed(var shelf) ->
          shelf.fold(
              sh ->
                  Next.<Studio, Message>of(
                      page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().themes(sh)))),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not list the themes", e));
      case SettingsMessage.ExtensionsListed(var installed) ->
          installed.fold(
              list ->
                  Next.<Studio, Message>of(
                      page.isEmpty() ? s : s.settingsPage(Optional.of(page.get().installed(list)))),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not list the extensions", e));
      case SettingsMessage.SetTheme(var choice) -> wear(s, choice);
      case SettingsMessage.ImportTheme() ->
          Next.of(s, Requests.ask(new ChooseThemeFile(), SettingsMessage.ThemeChosen::new));
      case SettingsMessage.ThemeChosen(var file) ->
          file.fold(
              f ->
                  f.map(p -> wear(s, new ThemeChoice.Imported(p.toAbsolutePath().normalize())))
                      .orElseGet(() -> Next.of(s)),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not choose a theme", e));
      case SettingsMessage.InstallExtension(var folder) ->
          Next.of(
              s, Requests.ask(new ChooseExtension(folder), SettingsMessage.ExtensionChosen::new));
      case SettingsMessage.ExtensionChosen(var source) ->
          source.fold(
              f ->
                  f.map(p ->
                          Next.<Studio, Message>of(
                              s,
                              Requests.ask(
                                  new InstallExtension(p),
                                  SettingsMessage.ExtensionInstalled::new)))
                      .orElseGet(() -> Next.of(s)),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not choose an extension", e));
      case SettingsMessage.ExtensionInstalled(var installed) ->
          installed.fold(
              i -> installed(s, i),
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not install the extension", e));
      case SettingsMessage.AskRemove(var id) ->
          Next.of(
              page.isEmpty()
                  ? s
                  : s.settingsPage(Optional.of(page.get().removing(Optional.of(id)))));
      case SettingsMessage.Remove(var remove) -> {
        var id = page.flatMap(SettingsPage::removing);
        if (id.isEmpty()) {
          yield Next.of(s);
        }
        var asked = s.settingsPage(Optional.of(page.get().removing(Optional.empty())));
        var x = id.get();
        yield remove
            ? Next.of(
                asked,
                Requests.ask(
                    new UninstallExtension(x), r -> new SettingsMessage.ExtensionRemoved(x, r)))
            : Next.of(asked);
      }
      case SettingsMessage.ExtensionRemoved(var id, var removed) ->
          removed.fold(
              ok -> {
                var name =
                    page.flatMap(p -> p.extension(id)).map(i -> i.manifest().name()).orElse(id);
                var told = Notify.show(s, Kit.Tone.SUCCESS, "Removed " + name, "");
                return Next.of(told.state(), told.cmd().combine(lists()));
              },
              e -> Notify.show(s, Kit.Tone.ERROR, "Could not remove the extension", e));
      case SettingsMessage.BrowseGallery() ->
          page.map(p -> search(s, p, p.browse().query())).orElseGet(() -> Next.of(s));
      case SettingsMessage.BrowseTyped(var q) ->
          page.map(
                  p -> {
                    var b = p.browse().search(q);
                    return Next.<Studio, Message>of(
                        s.settingsPage(Optional.of(p.browse(b))),
                        Cmd.after(BROWSE_REST, new SettingsMessage.BrowseSearch(b.attempt())));
                  })
              .orElseGet(() -> Next.of(s));
      case SettingsMessage.BrowseSearch(var attempt) ->
          page.filter(p -> p.browse().attempt() == attempt)
              .map(p ->
                  Next.<Studio, Message>of(
                      s,
                      Requests.ask(
                          new SearchGallery(p.browse().query()),
                          r -> new SettingsMessage.BrowseFound(attempt, r))))
              .orElseGet(() -> Next.of(s));
      case SettingsMessage.BrowseFound(var attempt, var found) ->
          Next.of(
              page.filter(p -> p.browse().attempt() == attempt)
                  .map(p -> s.settingsPage(Optional.of(p.browse(p.browse().found(found)))))
                  .orElse(s));
      case SettingsMessage.InstallListing(var listing) ->
          Next.of(
              page.map(p ->
                      s.settingsPage(
                          Optional.of(p.browse(p.browse().installing(listing.id(), true)))))
                  .orElse(s),
              Requests.ask(
                  new InstallListing(listing),
                  r -> new SettingsMessage.ListingInstalled(listing.id(), listing.title(), r)));
      case SettingsMessage.ListingInstalled(var id, var title, var installed) -> {
        var here =
            page.map(p -> s.settingsPage(Optional.of(p.browse(p.browse().installing(id, false)))))
                .orElse(s);
        yield installed.fold(
            i -> installed(here, i),
            e -> Notify.show(here, Kit.Tone.ERROR, "Could not install " + title, e));
      }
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

  /** How long typing in the registry search rests before it runs. */
  static final Duration BROWSE_REST = Duration.ofMillis(300);

  /**
   * The Skills &amp; MCP page read as it is shown: that page asks for its own store, so the section
   * is opened by sending it its message.
   */
  private static Cmd<Message> maybeSetup(Setting.Section section) {
    return section == Setting.Section.SETUP ? Requests.send(new SetupMessage.Show()) : Cmd.none();
  }

  /** What the page lists as it opens: the fonts, the themes and the extensions installed. */
  private static Cmd<Message> lists() {
    return Cmd.batch(
        Requests.ask(
            new ListFonts(), r -> new SettingsMessage.FontsListed(r.fold(x -> x, e -> List.of()))),
        Requests.ask(new ListThemes(), SettingsMessage.ThemesListed::new),
        Requests.ask(new ListExtensions(), SettingsMessage.ExtensionsListed::new));
  }

  /**
   * {@code s} wearing {@code choice}, kept: the look of a theme the page lists at once, another
   * theme file's once read; the syntax colours a tab gave dropped.
   */
  private static Next<Studio, Message> wear(Studio s, ThemeChoice choice) {
    var offer =
        s.settingsPage().stream()
            .flatMap(p -> p.themes().themes().stream())
            .filter(o -> o.choice().equals(choice))
            .findFirst();
    var shown =
        offer.map(o -> s.imported(Optional.of(o.look()))).orElse(s).tabSyntax(Optional.empty());
    var kept = keep(shown, s.settings().theme(choice));
    if (offer.isEmpty() && choice instanceof ThemeChoice.Imported(var file)) {
      return Next.of(
          kept.state(),
          kept.cmd()
              .combine(Requests.ask(new ReadTheme(file), r -> new ThemeMessage.Read(choice, r))));
    }
    return kept;
  }

  /** An extension just installed: said, and the themes and extensions listed again. */
  private static Next<Studio, Message> installed(Studio s, Installed i) {
    var themes = i.manifest().themes().size();
    var about =
        themes == 0
            ? "Version " + i.entry().version()
            : themes == 1 ? "Its theme is in Appearance." : themes + " themes in Appearance.";
    var told = Notify.show(s, Kit.Tone.SUCCESS, "Installed " + i.manifest().name(), about);
    return Next.of(told.state(), told.cmd().combine(lists()));
  }

  private static Next<Studio, Message> search(Studio s, SettingsPage p, String q) {
    var b = p.browse().search(q);
    return Next.of(
        s.settingsPage(Optional.of(p.browse(b))),
        Requests.ask(new SearchGallery(q), r -> new SettingsMessage.BrowseFound(b.attempt(), r)));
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
