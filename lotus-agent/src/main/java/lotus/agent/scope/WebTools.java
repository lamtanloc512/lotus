package lotus.agent.scope;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The coding agent's way to the web: {@code web_fetch} reads one http or https page and returns its text. One
 * GET, no cookies, no credentials, no body; redirects are followed but never from https down to http; only
 * text, JSON and XML come back, and no more than {@link #MAX_BODY_BYTES} of the body is read. It sends the
 * address off the machine, so the agent never runs it without the user's yes except in the mode that runs
 * everything ({@link Agents} sets that).
 *
 * <p>Engine (OOP) with no state beyond its two time limits: each call builds its own client and shuts it down,
 * so nothing outlives a call and any thread may call it. It lives beside {@link ProjectTools} rather than in
 * it because it has no project folder and a different permission. The decisions (which address, which type, how
 * the result reads) are the pure functions of {@link WebPages} and {@link HtmlText}.
 */
public final class WebTools {

    /** The most bytes of a body read; a longer body is cut there and the rest never leaves the socket. */
    static final int MAX_BODY_BYTES = 2 * 1024 * 1024;
    /** The most bytes of an error page read, for the start of it shown with the status. */
    private static final int MAX_ERROR_BYTES = 64 * 1024;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(30);
    private static final String USER_AGENT = "Lotuspad/0.1 (coding agent; web_fetch)";
    private static final String ACCEPT = "text/html,text/plain,application/json,application/xml;q=0.9,*/*;q=0.1";

    private final Duration connectTimeout;
    private final Duration totalTimeout;

    WebTools() {
        this(CONNECT_TIMEOUT, TOTAL_TIMEOUT);
    }

    /** A tool that gives up connecting after {@code connectTimeout} and the whole request after {@code totalTimeout}. */
    WebTools(Duration connectTimeout, Duration totalTimeout) {
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        this.totalTimeout = Objects.requireNonNull(totalTimeout, "totalTimeout");
    }

    @Tool(name = "web_fetch", description = "Fetch a web page or API response over http or https and return it as"
            + " text: HTML becomes readable text with its links, JSON, XML and plain text come as they are. Use it"
            + " for pages the user points to or that the task clearly needs, such as documentation, an API"
            + " reference or an issue. One GET request, no login or cookies; other content types are refused."
            + " The user is asked before each fetch unless they allow everything. The result starts with the final URL, status and content type.")
    public String webFetch(@ToolParam(name = "url", description = "An absolute http or https address") String url,
                           @ToolParam(name = "max_chars", description = "Most characters of text to return"
                                   + " (default 20000, at most 100000)", required = false) Integer maxChars) {
        return switch (WebPages.target(url)) {
            case WebPages.Target.Refused refused -> refused.error();
            case WebPages.Target.Allowed allowed -> {
                try {
                    yield fetch(allowed.uri(), WebPages.limit(maxChars));
                } catch (IOException | IllegalArgumentException e) {
                    yield "Error: " + WebPages.describe(e, allowed.uri());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    yield "Error: the fetch was stopped";
                }
            }
        };
    }

    private String fetch(URI uri, int limit) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + totalTimeout.toNanos();
        var client = HttpClient.newBuilder().connectTimeout(connectTimeout).followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        try {
            var request = HttpRequest.newBuilder(uri).timeout(totalTimeout).header("User-Agent", USER_AGENT)
                    .header("Accept", ACCEPT).GET().build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var in = response.body()) {
                return answer(response, in, limit, deadline);
            }
        } finally {
            client.shutdownNow();
        }
    }

    private static String answer(HttpResponse<InputStream> response, InputStream in, int limit, long deadline)
            throws IOException, InterruptedException {
        int status = response.statusCode();
        var url = response.uri();
        var type = response.headers().firstValue("content-type").orElse("");
        if (status >= 300 && status < 400) {
            return WebPages.unfollowed(url, status, response.headers().firstValue("location").orElse(""));
        }
        if (status >= 400) {
            var snippet = WebPages.isText(type)
                    ? WebPages.textOf(type, readCapped(in, MAX_ERROR_BYTES, deadline).bytes(), true) : "";
            return WebPages.httpError(url, status, snippet);
        }
        if (!type.isEmpty() && !WebPages.isText(type)) {
            return WebPages.refused(type, response.headers().firstValueAsLong("content-length").orElse(-1));
        }
        var body = readCapped(in, MAX_BODY_BYTES, deadline);
        if (type.isEmpty() && body.bytes().length > 0) {
            return WebPages.refused(type, body.cut() ? -1 : body.bytes().length);
        }
        return WebPages.page(url, status, type, WebPages.textOf(type, body.bytes(), body.cut()), body.cut(), limit,
                MAX_BODY_BYTES);
    }

    /** What was read of a body: its bytes, and whether the body went on past them. */
    record Body(byte[] bytes, boolean cut) {
    }

    /** At most {@code cap} bytes of {@code in}: one more is read to learn whether the body went on, no more. */
    static Body readCapped(InputStream in, int cap) throws IOException {
        var bytes = in.readNBytes(cap + 1);
        return bytes.length > cap ? new Body(java.util.Arrays.copyOf(bytes, cap), true) : new Body(bytes, false);
    }

    /**
     * {@link #readCapped(InputStream, int)} under the whole request's {@code deadline} ({@link System#nanoTime}):
     * a watchdog closes the stream when it passes, which turns a server that stalls mid-body into a timeout.
     */
    private static Body readCapped(InputStream in, int cap, long deadline) throws IOException, InterruptedException {
        var expired = new AtomicBoolean();
        var watchdog = Thread.ofVirtual().start(() -> {
            try {
                TimeUnit.NANOSECONDS.sleep(Math.max(0, deadline - System.nanoTime()));
                expired.set(true);
                in.close();
            } catch (InterruptedException | IOException e) {
                // the body was read first, or the stream was already closed: nothing to stop
            }
        });
        try {
            var body = readCapped(in, cap);
            if (expired.get()) {
                throw new HttpTimeoutException("the body did not arrive in time");
            }
            return body;
        } catch (IOException e) {
            if (expired.get()) {
                throw new HttpTimeoutException("the body did not arrive in time");
            }
            throw e;
        } finally {
            watchdog.interrupt();
        }
    }
}
