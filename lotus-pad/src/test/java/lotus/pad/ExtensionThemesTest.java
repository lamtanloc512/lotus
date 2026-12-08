package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Color;
import lotus.api.Platform;
import lotus.api.Result;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.git.GitPort;
import lotus.kit.Look;
import lotus.kit.Theme;
import lotus.pad.agent.SessionStore;
import lotus.pad.look.ExtensionIndex;
import lotus.pad.look.ExtensionManifest;
import lotus.pad.look.ThemeChoice;
import lotus.pad.lsp.LanguagePort;
import lotus.process.ProcessPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Themes from installed extensions in Settings, Appearance: installing a package puts its theme on
 * and lists it, choosing it again from its row is saved, it is read at launch, and removing the
 * extension goes back to the default.
 */
class ExtensionThemesTest {

  @TempDir Path dir;

  private final List<Prefs> saved = new ArrayList<>();
  private List<Path> chosen = List.of();

  private Headless<Pad.Model, Pad.Msg> start(Extensions store, Prefs prefs) throws IOException {
    return start(store, prefs, Gallery.NONE);
  }

  private Headless<Pad.Model, Pad.Msg> start(Extensions store, Prefs prefs, Gallery gallery)
      throws IOException {
    var root = Files.createDirectories(dir.resolve("project"));
    var env =
        new Pad.Env(
            () -> {},
            Optional::empty,
            p -> {},
            new SettingsTest.Recording(),
            saved::add,
            Pad.Watcher.NONE,
            Pad.Shell.NONE,
            () -> chosen,
            LanguagePort.NONE,
            SessionStore.NONE,
            GitPort.NONE,
            ProcessPort.NONE,
            HotExit.Backups.NONE,
            Consoles.immediate(ProcessPort.NONE),
            HotExit.Backups.NONE,
            store,
            gallery);
    return Headless.start(
            Lotuspad.program(
                root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
            Size.of(1300, 820),
            TextMeasurer.monospace(),
            Platform.MAC)
        .settle();
  }

  private static String hex(Color c) {
    return String.format("#%08X", c.argb());
  }

  private Path vsix() throws IOException {
    return ExtensionsTest.zip(
        dir.resolve("owl.vsix"),
        Map.of(
            "extension/package.json",
            ExtensionsTest.packageJson("1.0.0"),
            "extension/themes/owl.json",
            ExtensionsTest.THEME));
  }

  private static final ThemeChoice.Installed OWL =
      new ThemeChoice.Installed("sdras.night-owl", "Night Owl");

  @Test
  void anInstalledPackagesThemeIsPutOnListedAndRemoved() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    chosen = List.of(vsix());
    var app = start(store, Prefs.DEFAULT);
    app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
    assertThat(app.dump())
        .contains("text \"Extensions\"")
        .contains("text \"Install Extension…\"")
        .doesNotContain("text \"Night Owl\"");

    app.press("Install Extension…").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(OWL);
    assertThat(saved.getLast().theme()).isEqualTo(OWL);
    var look = app.state().imported().orElseThrow();
    assertThat(look.theme().background()).isEqualTo(Color.hex(0x011627));
    assertThat(app.dump())
        .contains("text \"Night Owl\"")
        .contains("text \"1.0.0\"")
        .contains("text \"Remove\"")
        .contains("background=" + hex(look.theme().background()));
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .contains("Installed Night Owl");

    app.press("Light Modern").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(new ThemeChoice.Bundled("light-modern"));
    app.press("Night Owl").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(OWL);
    assertThat(app.state().imported()).isPresent();

    app.press("Remove").settle();
    assertThat(store.list().installed()).isNotEmpty(); // removing asks first
    assertThat(app.state().toasts().alert())
        .map(Alerts.Alert::title)
        .contains("Remove this extension?");
    app.send(new Alerts.Confirm()).settle();
    assertThat(store.list().installed()).isEmpty();
    assertThat(app.state().prefs().theme()).isEqualTo(ThemeChoice.AUTO);
    assertThat(app.dump())
        .doesNotContain("text \"Night Owl\"")
        .contains("background=" + hex(Look.modern(false).theme().background()));
  }

  @Test
  void anInstalledThemeNamedInTheSettingsIsReadAtLaunch() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    store.install(vsix(), ExtensionIndex.Source.FILE);
    var app = start(store, Prefs.DEFAULT.theme(OWL));
    assertThat(app.state().imported().orElseThrow().theme().background())
        .isEqualTo(Color.hex(0x011627));
  }

  @Test
  void aThemeWhoseExtensionWentMissingFallsBackToModernWithANotice() throws IOException {
    var app = start(new Extensions.Folder(dir.resolve("extensions")), Prefs.DEFAULT.theme(OWL));
    assertThat(app.state().imported()).isEmpty();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .contains("Could not read the theme");
    assertThat(app.dump()).contains("background=" + hex(Look.modern(false).theme().background()));
  }

  @Test
  void aPackageThatIsNotAnExtensionSaysWhyAndChangesNothing() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    chosen = List.of(ExtensionsTest.zip(dir.resolve("bad.vsix"), Map.of("readme.txt", "hi")));
    var app = start(store, Prefs.DEFAULT);
    app.send(new Settings.Show(Settings.Section.APPEARANCE))
        .settle()
        .press("Install Extension…")
        .settle();
    assertThat(app.state().prefs()).isEqualTo(Prefs.DEFAULT);
    assertThat(saved).isEmpty();
    assertThat(app.state().toasts().shown())
        .extracting(Toasts.Toast::title)
        .anyMatch(t -> t.startsWith("Could not install"));
  }

  /** A registry that offers Night Owl to every search but "nothing", and records the searches. */
  private final class Offering implements Gallery {
    final List<String> searched = new ArrayList<>();

    @Override
    public List<Listing> search(String query) {
      searched.add(query);
      return query.equals("nothing") ? List.of() : List.of(GalleryTest.OWL);
    }

    @Override
    public Details details(Listing listing) {
      return Gallery.OpenVsx.details(
          listing,
          List.of(
              new ExtensionManifest.Theme(
                  "Night Owl", ExtensionManifest.Ui.DARK, "themes/owl.json")),
          GalleryTest.ABOUT,
          "# Night Owl\n\nFor **night** owls.");
    }

    @Override
    public Path fetch(Listing listing, Path into) throws IOException {
      return Files.copy(vsix(), into.resolve("owl.vsix"));
    }
  }

  @Test
  void aThemeFoundOnOpenVsxInstallsAndIsPutOn() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    var gallery = new Offering();
    var app = start(store, Prefs.DEFAULT, gallery);
    app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
    assertThat(gallery.searched).isEmpty();
    app.press("Find Themes on Open VSX…").settle();
    assertThat(gallery.searched).containsExactly("");
    assertThat(app.dump())
        .contains("text \"Night Owl\"")
        .contains("text \"sdras · 1.0.0 · 3 downloads\"")
        .contains("text \"Install\"");

    app.press("Install").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(OWL);
    assertThat(store.list().get("sdras.night-owl").orElseThrow().entry().source())
        .isEqualTo(ExtensionIndex.Source.OPEN_VSX);
    assertThat(app.dump()).contains("text \"Installed\"").contains("text \"Remove\"");
  }

  @Test
  void typingSearchesOnceItRestsAndAnOlderAnswerIsDropped() throws IOException {
    var gallery = new Offering();
    var app = start(new Extensions.Folder(dir.resolve("extensions")), Prefs.DEFAULT, gallery);
    app.send(new Settings.Show(Settings.Section.APPEARANCE))
        .settle()
        .press("Find Themes on Open VSX…")
        .settle();
    app.send(new Settings.BrowseTyped("no")).send(new Settings.BrowseTyped("nothing")).settle();
    assertThat(gallery.searched).containsExactly("");
    assertThat(app.dump()).contains("text \"Searching Open VSX…\"");
    app.advance(Settings.BROWSE_REST).settle();
    assertThat(gallery.searched).containsExactly("", "nothing");
    assertThat(app.dump()).contains("No colour themes match").contains("nothing");
    app.send(new Settings.BrowseFound(1, Result.ok(List.of(GalleryTest.OWL)))).settle();
    assertThat(app.dump()).doesNotContain("text \"Night Owl\"");
  }

  @Test
  void aListingShowsItsDetailsAndEachThemeAsItLooks() throws IOException {
    var store = new Extensions.Folder(dir.resolve("extensions"));
    var app = start(store, Prefs.DEFAULT, new Offering());
    app.send(new Settings.Show(Settings.Section.APPEARANCE))
        .settle()
        .press("Find Themes on Open VSX…")
        .settle();
    app.press("sdras · 1.0.0 · 3 downloads").settle();
    assertThat(app.dump())
        .contains("text \"All Results\"")
        .contains("verified publisher")
        .contains("text \"Color Theme\"")
        .contains("text \"Licence: MIT\"")
        .contains("text \"Source\"")
        .contains("text \"Themes\"")
        .contains("text \"Dark\"")
        .contains("text \"Details\"")
        .contains("night")
        .doesNotContain("__web_extension")
        .doesNotContain("Search themes on Open VSX");
    assertThat(store.list().installed()).isEmpty();
    assertThat(app.dump()).contains("color=" + hex(Color.hex(0x637777)));

    app.press("Dark").settle();
    assertThat(app.state().prefs().theme()).isEqualTo(OWL);
    assertThat(store.list().installed()).hasSize(1);
    assertThat(app.dump()).contains("text \"Installed\"");

    app.press("All Results").settle();
    assertThat(app.dump())
        .contains("Search themes on Open VSX")
        .doesNotContain("text \"All Results\"");
  }
}
