package lotus.pad;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A publisher's pages and files, in memory: what {@link ManagedServers} fetches in tests, with failures on request. */
final class FakeNet implements ManagedServers.Transport {

    final Map<String, String> pages = new HashMap<>();
    final Map<String, byte[]> files = new HashMap<>();
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    /** When set, a download sends this many bytes then fails, as a cut connection does. */
    volatile int cutAfter = -1;
    volatile long pause;

    FakeNet page(String url, String text) {
        pages.put(url, text);
        return this;
    }

    FakeNet file(String url, byte[] bytes) {
        files.put(url, bytes);
        return this;
    }

    @Override
    public String text(URI uri) throws IOException {
        requests.add("GET " + uri);
        var text = pages.get(uri.toString());
        if (text == null) {
            throw new IOException("404 " + uri);
        }
        return text;
    }

    @Override
    public void download(URI uri, Path to, Archive.Progress progress) throws IOException {
        requests.add("DOWNLOAD " + uri);
        var bytes = files.get(uri.toString());
        if (bytes == null) {
            throw new IOException("404 " + uri);
        }
        if (pause > 0) {
            try {
                Thread.sleep(pause);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (cutAfter >= 0) {
            Files.write(to, java.util.Arrays.copyOf(bytes, Math.min(cutAfter, bytes.length)));
            throw new IOException("the download ended early: " + cutAfter + " of " + bytes.length + " bytes");
        }
        Files.write(to, bytes);
        progress.at(bytes.length / 2, bytes.length);
        progress.at(bytes.length, bytes.length);
    }

    long downloads() {
        return requests.stream().filter(r -> r.startsWith("DOWNLOAD")).count();
    }

    /** Serves JDT LS version {@code version} as a tarball made of {@code tar}, with its correct sum. */
    FakeNet jdtls(String version, Archives.Tar tar) {
        var name = "jdt-language-server-" + version + ".tar.gz";
        var url = "https://download.eclipse.org/jdtls/snapshots/" + name;
        var bytes = tar.gz();
        page("https://download.eclipse.org/jdtls/snapshots/latest.txt", name + "\n");
        file(url, bytes);
        page(url + ".sha256", Checksum.of(bytes).hex() + "\n");
        return this;
    }

    /** A JDT LS tarball with what the launcher needs. */
    static Archives.Tar jdtlsTar(String marker) {
        return new Archives.Tar().dir("plugins/").file("plugins/org.eclipse.equinox.launcher_1.7.0.jar", marker)
                .file("config_mac_arm/config.ini", "x").file("config_mac/config.ini", "x").file("config_linux/config.ini", "x")
                .file("config_win/config.ini", "x");
    }
}
