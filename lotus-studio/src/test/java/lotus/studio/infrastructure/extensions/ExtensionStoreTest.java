package lotus.studio.infrastructure.extensions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import lotus.studio.domain.extensions.ExtensionIndex;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.extensions.Semver;
import lotus.studio.infrastructure.theme.ThemeFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The extensions folder and the registry: a .vsix, a .lotusext and a folder install, a new version
 * replaces the old, uninstall removes it, an installed theme reads as a look; a package that climbs
 * out of its folder (zip slip) or is too large is refused and leaves what was there; a download is
 * kept only when it is what the registry published.
 */
class ExtensionStoreTest {

  @TempDir Path dir;

  static final String THEME =
      """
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
    """
        .formatted(version);
  }

  static Path zip(Path file, Map<String, String> entries) throws IOException {
    try (var out = new ZipOutputStream(Files.newOutputStream(file))) {
      for (var e : entries.entrySet()) {
        out.putNextEntry(new ZipEntry(e.getKey()));
        out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
      }
    }
    return file;
  }

  Path vsix(String version) throws IOException {
    var entries = new LinkedHashMap<String, String>();
    entries.put("extension/package.json", packageJson(version));
    entries.put("extension/themes/owl.json", THEME);
    entries.put("[Content_Types].xml", "<Types/>");
    return zip(dir.resolve("owl-" + version + ".vsix"), entries);
  }

  private ExtensionStore store() {
    return new ExtensionStore(dir.resolve("extensions"));
  }

  @Test
  void aVsixInstallsAndItsThemeIsALook() throws IOException {
    var store = store();
    var installed = store.install(vsix("1.1.0"), ExtensionIndex.Source.FILE);
    assertThat(installed.id()).isEqualTo("sdras.night-owl");
    assertThat(store.list()).extracting(i -> i.manifest().name()).containsExactly("Night Owl");
    var themes = store.themes();
    assertThat(themes).hasSize(1);
    assertThat(themes.getFirst().file())
        .isEqualTo(dir.resolve("extensions/sdras.night-owl-1.1.0/themes/owl.json"));
    var look = ThemeFiles.read(themes.getFirst().file());
    assertThat(look.theme().darkMode()).isTrue();
  }

  @Test
  void aNewVersionReplacesTheOldAndUninstallRemovesIt() throws IOException {
    var store = store();
    store.install(vsix("1.0.0"), ExtensionIndex.Source.FILE);
    store.install(vsix("1.1.0"), ExtensionIndex.Source.FILE);
    assertThat(store.list())
        .extracting(i -> i.manifest().version().toString())
        .containsExactly("1.1.0");
    assertThat(dir.resolve("extensions/sdras.night-owl-1.0.0")).doesNotExist();
    store.uninstall("sdras.night-owl");
    assertThat(store.list()).isEmpty();
    assertThat(dir.resolve("extensions/sdras.night-owl-1.1.0")).doesNotExist();
  }

  @Test
  void aFolderAndALotusPackageInstall() throws IOException {
    var folder = Files.createDirectories(dir.resolve("midnight/themes"));
    Files.writeString(
        folder.getParent().resolve("lotus-extension.json"),
        """
        {"id": "acme.midnight", "name": "Midnight", "version": "1.0.0", "lotus": "^1.0.0",
         "contributes": {"themes": [{"label": "Midnight", "uiTheme": "vs-dark", "path": "themes/m.json"}]}}
        """);
    Files.writeString(folder.resolve("m.json"), THEME);
    var store = store();
    assertThat(store.install(folder.getParent(), ExtensionIndex.Source.FILE).id())
        .isEqualTo("acme.midnight");
    var entries = new LinkedHashMap<String, String>();
    entries.put(
        "pkg/lotus-extension.json",
        Files.readString(folder.getParent().resolve("lotus-extension.json"))
            .replace("acme.midnight", "acme.dusk"));
    entries.put("pkg/themes/m.json", THEME);
    store.install(zip(dir.resolve("dusk.lotusext"), entries), ExtensionIndex.Source.FILE);
    assertThat(store.list()).extracting(i -> i.id()).containsExactly("acme.dusk", "acme.midnight");
  }

  @Test
  void aPackageThatClimbsOutOfItsFolderIsRefusedAndLeavesWhatWasThere() throws IOException {
    var store = store();
    store.install(vsix("1.0.0"), ExtensionIndex.Source.FILE);
    for (var evil :
        new String[] {
          "../../evil.txt", "/abs/evil.txt", "extension/../../evil.txt", "a\\..\\..\\evil.txt"
        }) {
      var entries = new LinkedHashMap<String, String>();
      entries.put("extension/package.json", packageJson("2.0.0"));
      entries.put("extension/themes/owl.json", THEME);
      entries.put(evil, "pwned");
      var bad = zip(dir.resolve("bad.vsix"), entries);
      assertThatThrownBy(() -> store.install(bad, ExtensionIndex.Source.FILE))
          .isInstanceOf(IOException.class);
      Files.delete(bad);
    }
    assertThat(dir.resolve("evil.txt")).doesNotExist();
    assertThat(dir.getParent().resolve("evil.txt")).doesNotExist();
    assertThat(store.list())
        .extracting(i -> i.manifest().version().toString())
        .containsExactly("1.0.0");
    assertThat(dir.resolve("extensions/.staging")).isEmptyDirectory();
  }

  @Test
  void aPackageLargerThanItsLimitIsRefused() throws IOException {
    var entries = new LinkedHashMap<String, String>();
    entries.put("a.txt", "x".repeat(2000));
    var file = zip(dir.resolve("big.zip"), entries);
    assertThatThrownBy(() -> Unzip.extract(file, dir.resolve("out"), new Unzip.Limits(1000, 10)))
        .hasMessageContaining("more than");
    var many = new LinkedHashMap<String, String>();
    for (int i = 0; i < 5; i++) {
      many.put("f" + i, "x");
    }
    var crowded = zip(dir.resolve("many.zip"), many);
    assertThatThrownBy(() -> Unzip.extract(crowded, dir.resolve("out2"), new Unzip.Limits(1000, 3)))
        .hasMessageContaining("more than 3");
  }

  @Test
  void aPackageThatIsNotAnExtensionSaysWhy() throws IOException {
    var entries = new LinkedHashMap<String, String>();
    entries.put("readme.txt", "hello");
    var file = zip(dir.resolve("plain.vsix"), entries);
    assertThatThrownBy(() -> store().install(file, ExtensionIndex.Source.FILE))
        .hasMessageContaining("no extension folder");
    assertThatThrownBy(() -> store().install(dir.resolve("x.txt"), ExtensionIndex.Source.FILE))
        .hasMessageContaining("not a .vsix");
  }

  /** A registry of the test's own, serving one package and its digest. */
  private static final class Served implements OpenVsx.Transport {
    final Map<String, String> texts = new LinkedHashMap<>();
    final Map<String, Path> files = new LinkedHashMap<>();

    @Override
    public String text(URI uri) throws IOException {
      var t = texts.get(uri.getPath());
      if (t == null) {
        throw new IOException("404 " + uri);
      }
      return t;
    }

    @Override
    public void download(URI uri, Path to, long limit) throws IOException {
      var from = files.get(uri.getPath());
      if (from == null) {
        throw new IOException("404 " + uri);
      }
      if (Files.size(from) > limit) {
        throw new OpenVsx.TooLarge("too large");
      }
      Files.copy(from, to);
    }
  }

  private static final Listing OWL =
      new Listing("sdras", "night-owl", "Night Owl", "", new Semver(1, 1, 0, ""), 1);

  private Served served(Path vsix, String sha) {
    var served = new Served();
    var base = "/api/sdras/night-owl/1.1.0/file/";
    served.texts.put(base + "package.json", packageJson("1.1.0"));
    served.texts.put(base + "sdras.night-owl-1.1.0.sha256", sha + "  sdras.night-owl-1.1.0.vsix");
    served.files.put(base + "sdras.night-owl-1.1.0.vsix", vsix);
    return served;
  }

  @Test
  void aDownloadIsKeptOnlyWhenItIsWhatTheRegistryPublished() throws Exception {
    var vsix = vsix("1.1.0");
    var good = new OpenVsx(URI.create("https://open-vsx.test"), served(vsix, OpenVsx.sha256(vsix)));
    var fetched = good.fetch(OWL, Files.createDirectory(dir.resolve("down")));
    assertThat(store().install(fetched, ExtensionIndex.Source.OPEN_VSX).id())
        .isEqualTo("sdras.night-owl");
    var bad = new OpenVsx(URI.create("https://open-vsx.test"), served(vsix, "0".repeat(64)));
    assertThatThrownBy(() -> bad.fetch(OWL, Files.createDirectory(dir.resolve("down2"))))
        .hasMessageContaining("not what the registry published");
  }

  @Test
  void addressesAreOnTheRegistryAndEscaped() {
    var home = URI.create("https://open-vsx.org");
    assertThat(OpenVsx.searchUri(home, " night owl ").toString())
        .isEqualTo(
            "https://open-vsx.org/api/-/search?category=Themes&sortBy=downloadCount"
                + "&sortOrder=desc&size=30&query=night+owl");
    assertThat(OpenVsx.file(home, OWL, "package.json").toString())
        .isEqualTo("https://open-vsx.org/api/sdras/night-owl/1.1.0/file/package.json");
    assertThatThrownBy(() -> new OpenVsx(URI.create("http://open-vsx.org"), new Served()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
