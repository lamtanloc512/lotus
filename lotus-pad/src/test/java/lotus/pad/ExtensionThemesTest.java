package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lotus.api.Platform;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Look;
import lotus.kit.Theme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Themes from installed extensions in Settings, Appearance: installing a package puts its theme on and lists it,
 * choosing it again from its row is saved, it is read at launch, and removing the extension goes back to the default.
 */
class ExtensionThemesTest {

    @TempDir
    Path dir;

    private final List<Prefs> saved = new ArrayList<>();
    private List<Path> chosen = List.of();

    private Headless<Pad.Model, Pad.Msg> start(Extensions store, Prefs prefs) throws IOException {
        var root = Files.createDirectories(dir.resolve("project"));
        var env = new Pad.Env(() -> { }, Optional::empty, p -> { }, new SettingsTest.Recording(), saved::add,
                Pad.Watcher.NONE, Pad.Shell.NONE, () -> chosen, LanguagePort.NONE, SessionStore.NONE,
                lotus.git.GitPort.NONE, lotus.process.ProcessPort.NONE, HotExit.Backups.NONE,
                Consoles.immediate(lotus.process.ProcessPort.NONE), HotExit.Backups.NONE, store);
        return Headless.start(Lotuspad.program(root, Theme.light(), Optional.empty(), env, PadView.Chrome.PLAIN, prefs),
                Size.of(1300, 820), TextMeasurer.monospace(), Platform.MAC).settle();
    }

    private static String hex(lotus.api.Color c) {
        return String.format("#%08X", c.argb());
    }

    private Path vsix() throws IOException {
        return ExtensionsTest.zip(dir.resolve("owl.vsix"), Map.of("extension/package.json",
                ExtensionsTest.packageJson("1.0.0"), "extension/themes/owl.json", ExtensionsTest.THEME));
    }

    private static final ThemeChoice.Installed OWL = new ThemeChoice.Installed("sdras.night-owl", "Night Owl");

    @Test
    void anInstalledPackagesThemeIsPutOnListedAndRemoved() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        chosen = List.of(vsix());
        var app = start(store, Prefs.DEFAULT);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle();
        assertThat(app.dump()).contains("text \"Extensions\"").contains("text \"Install Extension…\"")
                .doesNotContain("text \"Night Owl\"");

        app.press("Install Extension…").settle();
        assertThat(app.state().prefs().theme()).isEqualTo(OWL);
        assertThat(saved.getLast().theme()).isEqualTo(OWL);
        var look = app.state().imported().orElseThrow();
        assertThat(look.theme().background()).isEqualTo(lotus.api.Color.hex(0x011627));
        assertThat(app.dump()).contains("text \"Night Owl\"").contains("text \"1.0.0\"").contains("text \"Remove\"")
                .contains("background=" + hex(look.theme().background()));
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Installed Night Owl");

        app.press("Light Modern").settle();
        assertThat(app.state().prefs().theme()).isEqualTo(new ThemeChoice.Bundled("light-modern"));
        app.press("Night Owl").settle();
        assertThat(app.state().prefs().theme()).isEqualTo(OWL);
        assertThat(app.state().imported()).isPresent();

        app.press("Remove").settle();
        assertThat(store.list().installed()).isEmpty();
        assertThat(app.state().prefs().theme()).isEqualTo(ThemeChoice.AUTO);
        assertThat(app.dump()).doesNotContain("text \"Night Owl\"")
                .contains("background=" + hex(Look.modern(false).theme().background()));
    }

    @Test
    void anInstalledThemeNamedInTheSettingsIsReadAtLaunch() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        store.install(vsix(), ExtensionIndex.Source.FILE);
        var app = start(store, Prefs.DEFAULT.theme(OWL));
        assertThat(app.state().imported().orElseThrow().theme().background()).isEqualTo(lotus.api.Color.hex(0x011627));
    }

    @Test
    void aThemeWhoseExtensionWentMissingFallsBackToModernWithANotice() throws IOException {
        var app = start(new Extensions.Folder(dir.resolve("extensions")), Prefs.DEFAULT.theme(OWL));
        assertThat(app.state().imported()).isEmpty();
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title).contains("Could not read the theme");
        assertThat(app.dump()).contains("background=" + hex(Look.modern(false).theme().background()));
    }

    @Test
    void aPackageThatIsNotAnExtensionSaysWhyAndChangesNothing() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        chosen = List.of(ExtensionsTest.zip(dir.resolve("bad.vsix"), Map.of("readme.txt", "hi")));
        var app = start(store, Prefs.DEFAULT);
        app.send(new Settings.Show(Settings.Section.APPEARANCE)).settle().press("Install Extension…").settle();
        assertThat(app.state().prefs()).isEqualTo(Prefs.DEFAULT);
        assertThat(saved).isEmpty();
        assertThat(app.state().toasts().shown()).extracting(Toasts.Toast::title)
                .anyMatch(t -> t.startsWith("Could not install"));
    }
}
