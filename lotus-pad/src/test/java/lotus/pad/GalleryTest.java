package lotus.pad;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lotus.api.Result;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Open VSX: a search's answer read purely (deprecated and broken entries left out, ids in lower case), the files'
 * addresses, the digest file; a fetch checks that the package gives a colour theme and matches the registry's SHA-256.
 */
class GalleryTest {

    static final String ANSWER = """
            {"offset": 0, "totalSize": 4, "extensions": [
              {"namespace": "enkia", "name": "tokyo-night", "displayName": "Tokyo Night", "version": "1.1.2",
               "description": "Downtown Tokyo at night.", "downloadCount": 180476, "deprecated": false},
              {"namespace": "old", "name": "gone", "version": "1.0.0", "deprecated": true},
              {"namespace": "PKief", "name": "material-icon-theme", "displayName": "Material Icon Theme",
               "version": "5.41.0", "downloadCount": 7037846},
              {"namespace": "bad", "name": "version", "version": "latest"},
              {"namespace": "", "name": "nobody", "version": "1.0.0"},
              "not an object"
            ]}
            """;

    @Example
    void anAnswerListsItsUsableExtensionsInOrder() {
        var found = ((Result.Ok<List<Gallery.Listing>>) Gallery.OpenVsx.parse(ANSWER)).value();
        assertThat(found).extracting(Gallery.Listing::id).containsExactly("enkia.tokyo-night", "pkief.material-icon-theme");
        var tokyo = found.getFirst();
        assertThat(tokyo.title()).isEqualTo("Tokyo Night");
        assertThat(tokyo.description()).isEqualTo("Downtown Tokyo at night.");
        assertThat(tokyo.version()).isEqualTo(new Semver(1, 1, 2, ""));
        assertThat(tokyo.downloads()).isEqualTo(180476);
        assertThat(found.get(1).namespace()).isEqualTo("PKief");
    }

    @Example
    void whatIsNotAnAnswerSaysSo() {
        assertThat(Gallery.OpenVsx.parse("<html>busy</html>")).isInstanceOf(Result.Err.class);
        assertThat(Gallery.OpenVsx.parse(null)).isInstanceOf(Result.Err.class);
        assertThat(Gallery.OpenVsx.parse("{}")).isEqualTo(Result.ok(List.of()));
    }

    @Property
    void readingAnAnswerNeverThrows(@ForAll String text) {
        assertThat(Gallery.OpenVsx.parse(text)).isNotNull();
        assertThat(Gallery.OpenVsx.digest(text)).isNotNull();
    }

    @Example
    void addressesAreOnTheRegistryAndEscaped() {
        var home = Gallery.OpenVsx.OPEN_VSX;
        var search = Gallery.OpenVsx.searchUri(home, " night owl&x ");
        assertThat(search.getHost()).isEqualTo("open-vsx.org");
        assertThat(search.getScheme()).isEqualTo("https");
        assertThat(search.getRawQuery()).contains("category=Themes").contains("sortBy=downloadCount")
                .endsWith("query=night+owl%26x");
        var listing = new Gallery.Listing("enkia", "tokyo-night", "Tokyo Night", "", new Semver(1, 1, 2, ""), 0);
        assertThat(Gallery.OpenVsx.file(home, listing, "package.json"))
                .isEqualTo(URI.create("https://open-vsx.org/api/enkia/tokyo-night/1.1.2/file/package.json"));
    }

    @Example
    void theDigestIsTheFirstRunOfSixtyFourHexDigits() {
        var hex = "79aaf590d5ad65ef1aac809b0e1981aa72e4992bf6a4e54bf9087e70f8aad264";
        assertThat(Gallery.OpenVsx.digest(hex)).contains(hex);
        assertThat(Gallery.OpenVsx.digest(hex.toUpperCase() + "  enkia.tokyo-night-1.1.2.vsix\n")).contains(hex);
        assertThat(Gallery.OpenVsx.digest("abc")).isEmpty();
    }

    static final String ABOUT = """
            {"namespace": "sdras", "name": "night-owl", "version": "1.0.0", "license": "MIT",
             "repository": "git+https://github.com/sdras/night-owl-vscode-theme.git",
             "timestamp": "2025-01-01T03:32:58.240458Z", "verified": true, "downloadSizes": {"universal": 1441564},
             "tags": ["__web_extension", "Color Theme", "Dark Theme", "Color Theme"],
             "files": {"readme": "https://open-vsx.org/api/sdras/night-owl/1.0.0/file/README.md"}}
            """;

    @Example
    void detailsReadWhatTheRegistrySays() {
        var d = Gallery.OpenVsx.details(OWL, List.of(), ABOUT, "# Night Owl\n\nFor owls.");
        assertThat(d.license()).isEqualTo("MIT");
        assertThat(d.repository()).isEqualTo("https://github.com/sdras/night-owl-vscode-theme");
        assertThat(d.published()).startsWith("2025-01-01");
        assertThat(d.size()).isEqualTo(1441564);
        assertThat(d.verified()).isTrue();
        assertThat(d.tags()).containsExactly("Color Theme", "Dark Theme");
        assertThat(d.readme()).isNotEmpty();
        assertThat(Gallery.OpenVsx.readme(Gallery.OpenVsx.OPEN_VSX, ABOUT))
                .contains(URI.create("https://open-vsx.org/api/sdras/night-owl/1.0.0/file/README.md"));
    }

    @Example
    void aReadmeOffTheRegistryOrALinkThatIsNotHttpsIsLeftOut() {
        assertThat(Gallery.OpenVsx.readme(Gallery.OpenVsx.OPEN_VSX, "{\"files\": {\"readme\": \"https://evil.example/r.md\"}}"))
                .isEmpty();
        assertThat(Gallery.OpenVsx.readme(Gallery.OpenVsx.OPEN_VSX, "{\"files\": {\"readme\": \"http://open-vsx.org/r.md\"}}"))
                .isEmpty();
        assertThat(Gallery.OpenVsx.https("javascript:alert(1)")).isEmpty();
        assertThat(Gallery.OpenVsx.https("git@github.com:a/b.git")).isEmpty();
        var d = Gallery.OpenVsx.details(OWL, List.of(), "{\"repository\": \"file:///etc/passwd\"}", null);
        assertThat(d.repository()).isEmpty();
        assertThat(d.readme()).isEmpty();
    }

    @Property
    void readingDetailsNeverThrows(@ForAll String about, @ForAll String readme) {
        assertThat(Gallery.OpenVsx.details(OWL, List.of(), about, readme)).isNotNull();
        assertThat(Gallery.OpenVsx.readme(Gallery.OpenVsx.OPEN_VSX, about)).isNotNull();
    }

    // ---- fetching ---------------------------------------------------------------------------------------

    private Path dir;

    @BeforeTry
    void folder() throws IOException {
        dir = Files.createTempDirectory("gallery");
    }

    @AfterTry
    void clean() throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** Serves files by path from memory, and counts what it was asked for. */
    static class Served implements ManagedServers.Transport {
        final Map<String, byte[]> files = new java.util.concurrent.ConcurrentHashMap<>();
        final List<String> asked = java.util.Collections.synchronizedList(new ArrayList<>());

        @Override
        public String text(URI uri) throws IOException {
            asked.add(uri.getPath());
            var bytes = files.get(uri.getPath());
            if (bytes == null) {
                throw new IOException("404 " + uri.getPath());
            }
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }

        @Override
        public void download(URI uri, Path to, Archive.Progress progress) throws IOException {
            asked.add(uri.getPath());
            var bytes = files.get(uri.getPath());
            if (bytes == null) {
                throw new IOException("404 " + uri.getPath());
            }
            progress.at(bytes.length, bytes.length);
            Files.write(to, bytes);
        }
    }

    static final Gallery.Listing OWL = new Gallery.Listing("sdras", "night-owl", "Night Owl", "", new Semver(1, 0, 0, ""), 3);

    static Served owl(Path dir) throws IOException {
        var served = new Served();
        var vsix = ExtensionsTest.zip(dir.resolve("served.vsix"), Map.of("extension/package.json",
                ExtensionsTest.packageJson("1.0.0"), "extension/themes/owl.json", ExtensionsTest.THEME));
        var bytes = Files.readAllBytes(vsix);
        var base = "/api/sdras/night-owl/1.0.0/file/";
        served.files.put(base + "package.json", ExtensionsTest.packageJson("1.0.0").getBytes());
        served.files.put(base + "sdras.night-owl-1.0.0.vsix", bytes);
        served.files.put(base + "sdras.night-owl-1.0.0.sha256", Gallery.OpenVsx.sha256(vsix).getBytes());
        return served;
    }

    @Example
    void aFetchedPackageMatchingItsDigestInstalls() throws IOException {
        var served = owl(dir);
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, served);
        var into = Files.createDirectory(dir.resolve("into"));
        var vsix = gallery.fetch(OWL, into);
        var store = new Extensions.Folder(dir.resolve("extensions"));
        assertThat(store.install(vsix, ExtensionIndex.Source.OPEN_VSX).entry().id()).isEqualTo("sdras.night-owl");
    }

    @Example
    void aPackageThatIsNotWhatTheRegistryPublishedIsRefused() throws IOException {
        var served = owl(dir);
        served.files.put("/api/sdras/night-owl/1.0.0/file/sdras.night-owl-1.0.0.sha256", "0".repeat(64).getBytes());
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, served);
        assertThatThrownBy(() -> gallery.fetch(OWL, Files.createDirectory(dir.resolve("into"))))
                .isInstanceOf(IOException.class).hasMessageContaining("not what the registry published");
    }

    @Example
    void anExtensionWithoutAColourThemeIsNotDownloaded() throws IOException {
        var served = owl(dir);
        served.files.put("/api/sdras/night-owl/1.0.0/file/package.json",
                "{\"name\": \"night-owl\", \"publisher\": \"sdras\", \"version\": \"1.0.0\", \"contributes\": {\"iconThemes\": []}}"
                        .getBytes());
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, served);
        assertThatThrownBy(() -> gallery.fetch(OWL, Files.createDirectory(dir.resolve("into"))))
                .isInstanceOf(IOException.class).hasMessageContaining("gives no colour theme");
        assertThat(served.asked).noneMatch(p -> p.endsWith(".vsix"));
    }

    @Example
    void aPackageLargerThanAThemeIsCutOff() throws IOException {
        var served = new Served() {
            @Override
            public void download(URI uri, Path to, Archive.Progress progress) throws IOException {
                Files.write(to, new byte[16]);
                progress.at(Gallery.OpenVsx.LIMIT + 1, 0);
            }
        };
        served.files.putAll(owl(dir).files);
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, served);
        assertThatThrownBy(() -> gallery.fetch(OWL, Files.createDirectory(dir.resolve("into"))))
                .isInstanceOf(IOException.class).hasMessageContaining("larger than a theme");
    }

    // ---- searching ----------------------------------------------------------------------------------

    static final String TWO = """
            {"extensions": [
              {"namespace": "PKief", "name": "material-icon-theme", "displayName": "Material Icon Theme", "version": "5.41.0"},
              {"namespace": "sdras", "name": "night-owl", "displayName": "Night Owl", "version": "1.0.0"},
              {"namespace": "slow", "name": "unknown", "displayName": "Unknown", "version": "2.0.0"}
            ]}
            """;

    static Served searching() {
        var served = new Served();
        served.files.put("/api/-/search", TWO.getBytes());
        served.files.put("/api/PKief/material-icon-theme/5.41.0/file/package.json",
                "{\"name\": \"material-icon-theme\", \"publisher\": \"PKief\", \"version\": \"5.41.0\", \"contributes\": {\"iconThemes\": [{\"id\": \"m\", \"label\": \"Material\", \"path\": \"./m.json\"}]}}"
                        .getBytes());
        served.files.put("/api/sdras/night-owl/1.0.0/file/package.json", ExtensionsTest.packageJson("1.0.0").getBytes());
        return served;
    }

    @Example
    void aSearchLeavesOutIconThemesAndKeepsWhatCouldNotBeAsked() throws IOException {
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, searching());
        assertThat(gallery.search("owl")).extracting(Gallery.Listing::id).containsExactly("sdras.night-owl", "slow.unknown");
    }

    @Example
    void whatAVersionGivesIsAskedOnce() throws IOException {
        var served = searching();
        var gallery = new Gallery.OpenVsx(Gallery.OpenVsx.OPEN_VSX, served);
        gallery.search("");
        int first = served.asked.size();
        assertThat(gallery.search("")).extracting(Gallery.Listing::id).containsExactly("sdras.night-owl", "slow.unknown");
        assertThat(served.asked.subList(first, served.asked.size()))
                .containsExactlyInAnyOrder("/api/-/search", "/api/slow/unknown/2.0.0/file/package.json");
        assertThat(gallery.known().size()).isEqualTo(2);
    }

    @Property
    void theKnownAnswersStayWithinTheirBound(@ForAll("keys") List<String> keys) {
        var known = new Gallery.OpenVsx.Known(8);
        for (var k : keys) {
            known.put(k, k.length() % 2 == 0);
            assertThat(known.get(k)).contains(k.length() % 2 == 0);
        }
        assertThat(known.size()).isLessThanOrEqualTo(8);
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<List<String>> keys() {
        return net.jqwik.api.Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(4).list().ofMaxSize(40);
    }
}
