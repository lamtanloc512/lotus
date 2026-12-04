package lotus.pad;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * {@link ManagedServers.Transport} over HTTPS with the JDK's client. Refuses any other scheme, and follows redirects
 * only while they stay on HTTPS (the client never goes from HTTPS to HTTP). A download that ends before the length
 * the server announced is an error, so a cut connection never leaves a file that looks whole. Thread-safe.
 */
final class HttpTransport implements ManagedServers.Transport {

    /** The one client, built at its first request: building it sets up TLS, which a launch should not wait for. */
    private static final class Shared {
        static final HttpClient CLIENT = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20)).build();
    }

    private HttpRequest.Builder request(URI uri) throws IOException {
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IOException("not an https address: " + uri);
        }
        return HttpRequest.newBuilder(uri).header("User-Agent", "Lotuspad").header("Accept", "*/*");
    }

    @Override
    public String text(URI uri) throws IOException {
        try {
            var response = Shared.CLIENT.send(request(uri).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) {
                throw new IOException(uri.getHost() + " answered " + response.statusCode() + " for " + uri.getPath());
            }
            return new String(response.body(), StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }

    @Override
    public void download(URI uri, Path to, Archive.Progress progress) throws IOException {
        try {
            var response = Shared.CLIENT.send(request(uri).timeout(Duration.ofMinutes(30)).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = response.body()) {
                if (response.statusCode() != 200) {
                    throw new IOException(uri.getHost() + " answered " + response.statusCode() + " for " + uri.getPath());
                }
                long total = response.headers().firstValueAsLong("content-length").orElse(0);
                long done = 0;
                long told = 0;
                try (var out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                    var buffer = new byte[1 << 16];
                    for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
                        out.write(buffer, 0, n);
                        done += n;
                        if (done - told >= (1 << 18)) {
                            told = done;
                            progress.at(done, total);
                        }
                    }
                }
                if (total > 0 && done != total) {
                    throw new IOException("the download of " + uri.getPath() + " ended early: " + done + " of " + total
                            + " bytes");
                }
                progress.at(done, total);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
