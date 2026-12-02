package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.tool.Toolkit;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.jqwik.api.Example;
import net.jqwik.api.lifecycle.AfterTry;
import net.jqwik.api.lifecycle.BeforeTry;

/** {@code web_fetch} against the JDK's own HTTP server on the loopback address: no test touches the network. */
class WebToolsTest {

    private HttpServer server;
    private final CountDownLatch release = new CountDownLatch(1);
    private final List<Map<String, List<String>>> requests = Collections.synchronizedList(new ArrayList<>());
    private WebTools tools;

    @BeforeTry
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        tools = new WebTools(Duration.ofSeconds(5), Duration.ofSeconds(10));
    }

    @AfterTry
    void stop() {
        release.countDown();
        server.stop(0);
        ((java.util.concurrent.ExecutorService) server.getExecutor()).shutdownNow();
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private void serve(String path, int status, String type, byte[] body) {
        server.createContext(path, ex -> {
            requests.add(Map.copyOf(ex.getRequestHeaders()));
            if (type != null) {
                ex.getResponseHeaders().add("Content-Type", type);
            }
            ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (var out = ex.getResponseBody()) {
                    out.write(body);
                }
            }
            ex.close();
        });
        server.start();
    }

    private void serve(String path, String type, String body) {
        serve(path, 200, type, body.getBytes(StandardCharsets.UTF_8));
    }

    @Example
    void anHtmlPageComesBackAsReadableText() {
        serve("/page", "text/html; charset=utf-8", """
                <html><head><title>Guide</title><script>var leak = 1;</script></head>
                <body><h1>Hello</h1><p>See <a href="https://example.org/more">more</a>.</p>
                <script>document.write("leak")</script></body></html>""");
        var result = tools.webFetch(url("/page"), null);
        assertThat(result).startsWith("URL: " + url("/page") + "\nStatus: 200\nContent-Type: text/html; charset=utf-8\n\n")
                .contains("Guide\n\nHello\n\nSee more (https://example.org/more).")
                .doesNotContain("leak").doesNotContain("<");
    }

    @Example
    void jsonComesBackAsItIs() {
        var json = "{\"a\": [1, 2,   3],\n  \"b\": \"<p>x</p>\"}";
        serve("/api", "application/json", json);
        assertThat(tools.webFetch(url("/api"), null)).endsWith("\n\n" + json)
                .contains("Content-Type: application/json");
    }

    @Example
    void xmlAndPlainTextComeBackAsTheyAre() {
        serve("/feed", "application/atom+xml", "<feed><title>t</title></feed>");
        alsoServe("/plain", "text/plain", "line 1\n\n\n\nline 2");
        assertThat(tools.webFetch(url("/feed"), null)).endsWith("<feed><title>t</title></feed>");
        assertThat(tools.webFetch(url("/plain"), null)).endsWith("line 1\n\n\n\nline 2");
    }

    /** Adds a second path to a server that already runs. */
    private void alsoServe(String path, String type, String body) {
        server.createContext(path, ex -> {
            ex.getResponseHeaders().add("Content-Type", type);
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            try (var out = ex.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    @Example
    void theCharsetOfTheContentTypeDecodesTheBody() {
        serve("/latin", 200, "text/plain; charset=ISO-8859-1", "café".getBytes(StandardCharsets.ISO_8859_1));
        assertThat(tools.webFetch(url("/latin"), null)).endsWith("café");
    }

    @Example
    void aRedirectIsFollowedAndTheFinalUrlReported() {
        server.createContext("/old", ex -> {
            ex.getResponseHeaders().add("Location", "/new");
            ex.sendResponseHeaders(301, -1);
            ex.close();
        });
        serve("/new", "text/plain", "arrived");
        var result = tools.webFetch(url("/old"), null);
        assertThat(result).startsWith("URL: " + url("/new") + "\nStatus: 200").endsWith("arrived");
    }

    private void redirect(String path, int status, String location) {
        server.createContext(path, ex -> {
            requests.add(Map.of("path", List.of(path)));
            ex.getResponseHeaders().add("Location", location);
            ex.sendResponseHeaders(status, -1);
            ex.close();
        });
    }

    private int hits(String path) {
        return (int) requests.stream().filter(r -> r.getOrDefault("path", List.of()).contains(path)).count();
    }

    @Example
    void aRedirectToAnotherHostIsReportedNotFollowed() {
        var secret = "http://localhost:" + server.getAddress().getPort() + "/secret";
        redirect("/old", 302, secret);
        serve("/secret", "text/plain", "TOP SECRET");
        var result = tools.webFetch(url("/old"), null);
        assertThat(result).doesNotStartWith("Error:").doesNotContain("TOP SECRET").contains("redirects to " + secret)
                .contains("its own web_fetch call");
        assertThat(hits("/secret")).isZero();
    }

    @Example
    void aRedirectToACloudMetadataAddressIsNeverRequested() {
        redirect("/docs", 302, "http://169.254.169.254/latest/meta-data/iam");
        server.start();
        var result = tools.webFetch(url("/docs"), null);
        assertThat(result).contains("redirects to http://169.254.169.254/latest/meta-data/iam")
                .contains("its own web_fetch call");
    }

    @Example
    void aRedirectToAnotherPortOfTheSameHostIsReportedToo() {
        var other = "http://127.0.0.1:" + (server.getAddress().getPort() + 1) + "/x";
        redirect("/old", 307, other);
        server.start();
        assertThat(tools.webFetch(url("/old"), null)).contains("redirects to " + other)
                .contains("its own web_fetch call");
    }

    @Example
    void aRedirectCarryingAUserNameIsRefused() {
        redirect("/old", 302, "http://user:pw@127.0.0.1:" + server.getAddress().getPort() + "/new");
        serve("/new", "text/plain", "arrived");
        var result = tools.webFetch(url("/old"), null);
        assertThat(result).startsWith("Error: ").contains("user name or password").doesNotContain("pw@");
        assertThat(hits("/new")).isZero();
    }

    @Example
    void aRedirectToAnotherSchemeIsRefused() {
        redirect("/old", 302, "file:///etc/passwd");
        server.start();
        assertThat(tools.webFetch(url("/old"), null)).startsWith("Error: ").contains("only http and https");
    }

    @Example
    void atMostFiveRedirectsAreFollowed() {
        for (int i = 0; i < 8; i++) {
            redirect("/hop" + i, 302, "/hop" + (i + 1));
        }
        alsoServe("/hop8", "text/plain", "end");
        redirect("/a0", 302, "/a1");
        redirect("/a1", 302, "/a2");
        redirect("/a2", 302, "/a3");
        redirect("/a3", 302, "/a4");
        redirect("/a4", 302, "/a5");
        alsoServe("/a5", "text/plain", "five hops");
        server.start();
        assertThat(tools.webFetch(url("/hop0"), null)).startsWith("Error: ").contains("too many redirects");
        assertThat(hits("/hop5")).isEqualTo(1);
        assertThat(hits("/hop6")).isZero();
        assertThat(tools.webFetch(url("/a0"), null)).endsWith("five hops");
    }

    @Example
    void slowRedirectHopsShareOneDeadline() {
        for (int i = 0; i < 5; i++) {
            int next = i + 1;
            server.createContext("/slow" + i, ex -> {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                ex.getResponseHeaders().add("Location", "/slow" + next);
                ex.sendResponseHeaders(302, -1);
                ex.close();
            });
        }
        serve("/slow5", "text/plain", "arrived");
        var limited = new WebTools(Duration.ofSeconds(5), Duration.ofMillis(1000));
        long start = System.nanoTime();
        var result = limited.webFetch(url("/slow0"), null);
        long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(result).isEqualTo("Error: timed out talking to 127.0.0.1");
        assertThat(took).isLessThan(1600);
    }

    @Example
    void aNotFoundIsAnErrorWithTheStartOfThePage() {
        serve("/missing", 404, "text/html", "<html><body><h1>Not here</h1><p>Try the index.</p></body></html>"
                .getBytes(StandardCharsets.UTF_8));
        assertThat(tools.webFetch(url("/missing"), null)).startsWith("Error: HTTP 404 from " + url("/missing"))
                .contains("Not here\n\nTry the index.").doesNotContain("<h1>");
    }

    @Example
    void aLongErrorPageIsCutToItsStart() {
        serve("/boom", 500, "text/plain", "x".repeat(5000).getBytes(StandardCharsets.UTF_8));
        var result = tools.webFetch(url("/boom"), null);
        assertThat(result).startsWith("Error: HTTP 500");
        assertThat(result.length()).isLessThan(700);
    }

    @Example
    void anErrorWithABinaryBodyGivesOnlyTheStatus() {
        serve("/gone", 410, "image/png", new byte[] {1, 2, 3});
        assertThat(tools.webFetch(url("/gone"), null)).isEqualTo("Error: HTTP 410 from " + url("/gone"));
    }

    @Example
    void aBinaryContentTypeIsRefusedWithItsTypeAndSize() {
        serve("/logo", 200, "image/PNG; foo=bar", new byte[1234]);
        assertThat(tools.webFetch(url("/logo"), null))
                .isEqualTo("Error: web_fetch only returns text, JSON and XML; this is image/png (1234 bytes)");
    }

    @Example
    void aBinaryTypeOfUnknownSizeSaysSo() {
        server.createContext("/stream", ex -> {
            ex.getResponseHeaders().add("Content-Type", "application/octet-stream");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                out.write(new byte[100]);
            }
        });
        server.start();
        assertThat(tools.webFetch(url("/stream"), null))
                .isEqualTo("Error: web_fetch only returns text, JSON and XML; this is application/octet-stream (size unknown)");
    }

    @Example
    void aBodyWithoutAContentTypeIsRefusedButAnEmptyOneIsNot() {
        serve("/untyped", 200, null, new byte[] {65, 66});
        alsoServe("/empty", "", "");
        assertThat(tools.webFetch(url("/untyped"), null)).startsWith("Error: web_fetch only returns text")
                .contains("no content type (2 bytes)");
        assertThat(tools.webFetch(url("/empty"), null)).endsWith("(no text)");
    }

    @Example
    void aBodyOverTheCapIsReadOnlyUpToTheCap() {
        var chunk = "abcdefghij".repeat(1000).getBytes(StandardCharsets.US_ASCII);
        var sent = new AtomicLong();
        server.createContext("/huge", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, 0);
            try (var out = ex.getResponseBody()) {
                for (int i = 0; i < 600; i++) { // 6 MB, three times the cap
                    out.write(chunk);
                    sent.addAndGet(chunk.length);
                }
            } catch (IOException e) {
                // the client stopped reading: what this test checks
            }
        });
        server.start();
        var result = tools.webFetch(url("/huge"), 100_000);
        assertThat(result).contains("[Cut: the first 100000 of at least " + WebTools.MAX_BODY_BYTES + " characters are shown")
                .contains("the page is larger than 2 MB and only its first 2 MB were read");
    }

    @Example
    void readingStopsOneByteAfterTheCapWhateverTheStreamHolds() throws IOException {
        var pulled = new AtomicLong();
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                pulled.incrementAndGet();
                return 'a';
            }

            @Override
            public int read(byte[] b, int off, int len) {
                pulled.addAndGet(len);
                java.util.Arrays.fill(b, off, off + len, (byte) 'a');
                return len;
            }
        };
        var body = WebTools.readCapped(endless, 1000);
        assertThat(body.cut()).isTrue();
        assertThat(body.bytes()).hasSize(1000);
        assertThat(pulled.get()).isEqualTo(1001);
        var small = WebTools.readCapped(new java.io.ByteArrayInputStream(new byte[10]), 1000);
        assertThat(small.cut()).isFalse();
        assertThat(small.bytes()).hasSize(10);
        var exact = WebTools.readCapped(new java.io.ByteArrayInputStream(new byte[1000]), 1000);
        assertThat(exact.cut()).isFalse();
    }

    @Example
    void maxCharsCutsTheTextAndSaysHowLongItWas() {
        serve("/long", "text/plain", "0123456789".repeat(100));
        var result = tools.webFetch(url("/long"), 50);
        assertThat(result).contains("\n\n" + "0123456789".repeat(5) + "\n[Cut: the first 50 of 1000 characters are shown;")
                .endsWith("]").doesNotContain("0123456789".repeat(6));
        assertThat(result.lines().toList().getLast()).startsWith("[Cut:");
    }

    @Example
    void maxCharsDefaultsToTwentyThousandAndStopsAtOneHundredThousand() {
        serve("/long", "text/plain", "x".repeat(150_000));
        assertThat(tools.webFetch(url("/long"), null)).contains("the first 20000 of 150000 characters");
        assertThat(tools.webFetch(url("/long"), 1_000_000)).contains("the first 100000 of 150000 characters")
                .doesNotContain("pass max_chars");
        assertThat(tools.webFetch(url("/long"), -5)).contains("the first 1 of 150000 characters");
        assertThat(WebPages.limit(null)).isEqualTo(20_000);
        assertThat(WebPages.limit(0)).isEqualTo(1);
    }

    @Example
    void textThatFitsHasNoNote() {
        serve("/short", "text/plain", "short");
        assertThat(tools.webFetch(url("/short"), 100)).doesNotContain("[Cut").endsWith("short");
    }

    @Example
    void otherSchemesAndNonUrlsAreRefused() {
        for (var bad : new String[] {"ftp://example.com/file", "file:///etc/passwd", "javascript:alert(1)",
                "docs.oracle.com/en", "not a url", "", "   ", "http://", "mailto:a@b.c", "//example.com"}) {
            assertThat(tools.webFetch(bad, null)).as(bad).startsWith("Error: ");
        }
        assertThat(tools.webFetch(null, null)).isEqualTo("Error: url is empty; give an http or https address");
        assertThat(tools.webFetch("ftp://example.com/file", null))
                .isEqualTo("Error: only http and https URLs can be fetched, not ftp://example.com/file");
        assertThat(tools.webFetch("file:///etc/passwd", null)).contains("only http and https");
        assertThat(tools.webFetch("not a url", null)).startsWith("Error: not a URL: not a url");
        assertThat(tools.webFetch("https://user:secret@example.com/", null)).contains("user name or password")
                .doesNotContain("secret");
    }

    @Example
    void aServerThatNeverAnswersEndsInATimeoutError() throws InterruptedException {
        server.createContext("/hang", ex -> {
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            ex.close();
        });
        server.start();
        var quick = new WebTools(Duration.ofMillis(300), Duration.ofMillis(300));
        long start = System.nanoTime();
        var result = quick.webFetch(url("/hang"), null);
        assertThat(result).isEqualTo("Error: timed out talking to 127.0.0.1");
        assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(2));
    }

    @Example
    void aServerThatStallsInTheBodyEndsInATimeoutError() {
        server.createContext("/stall", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, 0);
            try {
                var out = ex.getResponseBody();
                out.write("first part".getBytes(StandardCharsets.UTF_8));
                out.flush();
                release.await(10, TimeUnit.SECONDS);
                out.close();
            } catch (IOException | InterruptedException e) {
                // the client gave up
            }
        });
        server.start();
        var quick = new WebTools(Duration.ofMillis(500), Duration.ofMillis(500));
        long start = System.nanoTime();
        assertThat(quick.webFetch(url("/stall"), null)).isEqualTo("Error: timed out talking to 127.0.0.1");
        assertThat(System.nanoTime() - start).isLessThan(TimeUnit.SECONDS.toNanos(3));
    }

    @Example
    void aRefusedConnectionIsOneLine() throws IOException {
        int port;
        try (var socket = new java.net.ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        var result = tools.webFetch("http://127.0.0.1:" + port + "/", null);
        assertThat(result).startsWith("Error: could not connect to 127.0.0.1:" + port).doesNotContain("\n")
                .doesNotContain("Exception").doesNotContain("\tat ");
    }

    @Example
    void failuresAreDescribedInOneLineWithoutClassNames() {
        var uri = URI.create("https://docs.example.org/x");
        assertThat(WebPages.describe(new javax.net.ssl.SSLHandshakeException("handshake\nfailed"), uri))
                .isEqualTo("the secure connection to docs.example.org failed: handshake failed");
        assertThat(WebPages.describe(new javax.net.ssl.SSLHandshakeException("x",
                new java.security.cert.CertificateException("PKIX path building failed")), uri))
                .isEqualTo("the certificate of docs.example.org was rejected: PKIX path building failed");
        assertThat(WebPages.describe(new java.net.ConnectException("no route"),
                URI.create("http://h.example:8080/"))).isEqualTo("could not connect to h.example:8080: no route");
        assertThat(WebPages.describe(new java.net.ConnectException(),
                uri.resolve("/")).lines()).hasSize(1);
        assertThat(WebPages.describe(new IOException("boom", new java.nio.channels.UnresolvedAddressException()), uri))
                .isEqualTo("unknown host docs.example.org");
        assertThat(WebPages.describe(new java.net.http.HttpConnectTimeoutException("HTTP connect timed out"), uri))
                .isEqualTo("timed out talking to docs.example.org");
        assertThat(WebPages.describe(new IOException("too many redirects"), uri)).isEqualTo("IOException: too many redirects");
    }

    @Example
    void aRedirectThatIsNotFollowedIsExplained() {
        var url = URI.create("https://a.example/x");
        assertThat(WebPages.unfollowed(url, 302, "http://a.example/y")).contains("redirects to http://a.example/y")
                .contains("never goes from https down to http");
        assertThat(WebPages.unfollowed(url, 302, "")).isEqualTo("Error: HTTP 302 from https://a.example/x with nothing to read");
        serve("/nothing", 304, "text/plain", new byte[0]);
        assertThat(tools.webFetch(url("/nothing"), null)).isEqualTo("Error: HTTP 304 from " + url("/nothing")
                + " with nothing to read");
    }

    @Example
    void theRequestIsAPlainGetThatNamesLotuspadAndSendsNoCookies() {
        server.createContext("/cookie", ex -> {
            requests.add(Map.copyOf(ex.getRequestHeaders()));
            ex.getResponseHeaders().add("Set-Cookie", "session=abc");
            ex.getResponseHeaders().add("Content-Type", "text/plain");
            ex.sendResponseHeaders(200, 2);
            ex.getResponseBody().write("ok".getBytes(StandardCharsets.UTF_8));
            ex.close();
        });
        server.start();
        tools.webFetch(url("/cookie"), null);
        tools.webFetch(url("/cookie"), null);
        assertThat(requests).hasSize(2).allSatisfy(h -> {
            var lower = new java.util.TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
            lower.putAll(h);
            assertThat(lower.get("User-Agent")).singleElement().asString().startsWith("Lotuspad");
            assertThat(lower).doesNotContainKeys("Cookie", "Authorization", "Content-Length");
        });
    }

    @Example
    void theToolIsRegisteredWithItsTwoParametersAndOnlyTheUrlRequired() {
        var toolkit = new Toolkit();
        toolkit.registerTool(tools);
        var schema = toolkit.getToolSchemas().stream().filter(s -> s.getName().equals("web_fetch")).findFirst()
                .orElseThrow();
        assertThat(schema.getParameters()).containsEntry("required", List.of("url"));
        @SuppressWarnings("unchecked")
        var props = (Map<String, Object>) schema.getParameters().get("properties");
        assertThat(props).containsOnlyKeys("url", "max_chars");
    }

    @Example
    void anExchangeThatClosesWithoutAnswerIsAnError() {
        server.createContext("/drop", HttpExchange::close);
        server.start();
        assertThat(tools.webFetch(url("/drop"), null)).startsWith("Error: ").doesNotContain("\n");
    }
}
