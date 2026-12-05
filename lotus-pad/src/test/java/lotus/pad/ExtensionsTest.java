package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The extensions folder: a .vsix, a .lotusext and a folder install; a new version replaces the old one; a broken
 * package leaves what was there; uninstall removes the folder; an installed theme reads as a look.
 */
class ExtensionsTest {

    @TempDir
    Path dir;

    static final String THEME = """
            {
              // a comment, as VS Code themes have
              "name": "Night Owl",
              "type": "dark",
              "colors": { "editor.background": "#011627", "editor.foreground": "#d6deeb" },
              "tokenColors": [{ "scope": "comment", "settings": { "foreground": "#637777" } }],
            }
            """;

    static String packageJson(String version) {
        return """
                {"name": "night-owl", "publisher": "sdras", "displayName": "Night Owl", "version": "%s",
                 "contributes": {"themes": [{"label": "Night Owl", "uiTheme": "vs-dark", "path": "./themes/owl.json"}]}}
                """.formatted(version);
    }

    static Path zip(Path file, Map<String, String> entries) throws IOException {
        try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var e : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(e.getKey()));
                out.write(e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return file;
    }

    Path vsix(String version) throws IOException {
        return zip(dir.resolve("owl-" + version + ".vsix"), Map.of("extension/package.json", packageJson(version),
                "extension/themes/owl.json", THEME, "[Content_Types].xml", "<Types/>"));
    }

    @Test
    void aVsixInstallsAndItsThemeIsALook() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        var installed = store.install(vsix("1.1.0"), ExtensionIndex.Source.FILE);
        assertThat(installed.entry().id()).isEqualTo("sdras.night-owl");
        assertThat(store.list().installed()).extracting(i -> i.manifest().name()).containsExactly("Night Owl");
        assertThat(dir.resolve("extensions/sdras.night-owl-1.1.0/themes/owl.json")).exists();
        var look = store.theme("sdras.night-owl", "Night Owl");
        assertThat(look.name()).isEqualTo("Night Owl");
        assertThat(look.theme().darkMode()).isTrue();
        assertThat(dir.resolve("extensions/.staging")).isEmptyDirectory();
    }

    @Test
    void aNewVersionReplacesTheOldAndUninstallRemovesIt() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        store.install(vsix("1.0.0"), ExtensionIndex.Source.FILE);
        store.enable("sdras.night-owl", false);
        store.install(vsix("1.2.0"), ExtensionIndex.Source.OPEN_VSX);
        assertThat(dir.resolve("extensions/sdras.night-owl-1.0.0")).doesNotExist();
        var entry = store.list().installed().getFirst().entry();
        assertThat(entry.version().toString()).isEqualTo("1.2.0");
        assertThat(entry.enabled()).isTrue();
        assertThat(entry.source()).isEqualTo(ExtensionIndex.Source.OPEN_VSX);
        store.uninstall("sdras.night-owl");
        assertThat(store.list().installed()).isEmpty();
        assertThat(dir.resolve("extensions/sdras.night-owl-1.2.0")).doesNotExist();
    }

    @Test
    void aBrokenPackageLeavesWhatWasThere() throws IOException {
        var store = new Extensions.Folder(dir.resolve("extensions"));
        store.install(vsix("1.0.0"), ExtensionIndex.Source.FILE);
        var missing = zip(dir.resolve("broken.vsix"), Map.of("extension/package.json", packageJson("2.0.0")));
        assertThatThrownBy(() -> store.install(missing, ExtensionIndex.Source.FILE))
                .hasMessageContaining("names a file the extension does not have");
        var escaping = zip(dir.resolve("escape.vsix"), Map.of("extension/package.json", packageJson("2.0.0"),
                "../outside.txt", "x"));
        assertThatThrownBy(() -> store.install(escaping, ExtensionIndex.Source.FILE)).isInstanceOf(IOException.class);
        assertThat(dir.resolve("outside.txt")).doesNotExist();
        var notOne = zip(dir.resolve("nothing.vsix"), Map.of("extension/readme.md", "hi"));
        assertThatThrownBy(() -> store.install(notOne, ExtensionIndex.Source.FILE)).hasMessageContaining("no lotus-extension.json");
        assertThat(store.list().installed()).extracting(i -> i.entry().version().toString()).containsExactly("1.0.0");
    }

    @Test
    void aLotusPackageAndAFolderInstall() throws IOException {
        var manifest = """
                {"id": "acme.midnight", "name": "Midnight", "version": "0.3.0", "lotus": "^1.0.0",
                 "contributes": {"themes": [{"label": "Midnight", "uiTheme": "vs-dark", "path": "themes/midnight.json"}]}}
                """;
        var store = new Extensions.Folder(dir.resolve("extensions"));
        var pack = zip(dir.resolve("midnight.lotusext"), Map.of("midnight/lotus-extension.json", manifest,
                "midnight/themes/midnight.json", THEME));
        assertThat(store.install(pack, ExtensionIndex.Source.FILE).manifest().format())
                .isEqualTo(ExtensionManifest.Format.LOTUS);
        var folder = Files.createDirectories(dir.resolve("dev/owl/themes"));
        Files.writeString(folder.resolve("owl.json"), THEME);
        Files.writeString(folder.getParent().resolve("package.json"), packageJson("0.0.1"));
        store.install(folder.getParent(), ExtensionIndex.Source.FILE);
        assertThat(store.list().installed()).extracting(i -> i.entry().id())
                .containsExactly("acme.midnight", "sdras.night-owl");
        assertThat(store.theme("acme.midnight", "Midnight").name()).isEqualTo("Midnight");
    }

    @Test
    void aThemeIncludeMayNotLeaveTheExtension() throws IOException {
        var root = Files.createDirectories(dir.resolve("ext/themes"));
        Files.writeString(dir.resolve("secret.json"), THEME);
        Files.writeString(root.resolve("t.json"), "{\"include\": \"../../secret.json\"}");
        assertThatThrownBy(() -> Themes.read(root.resolve("t.json"), dir.resolve("ext"))).isInstanceOf(IOException.class);
    }
}
