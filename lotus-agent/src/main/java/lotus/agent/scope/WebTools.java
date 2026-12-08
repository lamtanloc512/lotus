package lotus.agent.scope;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import lotus.agent.scope.AgentSettings.Search;

/**
 * The coding agent's way to the web: {@code web_search} asks a search engine ({@link
 * AgentSettings.Search}: DuckDuckGo with no key, Brave Search or Tavily with the user's) and
 * returns a short ranked list of titles, addresses and snippets, read by the pure {@link Searches};
 * {@code web_fetch} reads one http or https page and returns its text. One GET, no cookies, no
 * credentials, no body; only text, JSON and XML come back, and no more than {@link #MAX_BODY_BYTES}
 * of the body is read. It sends the address off the machine, so the agent never runs it without the
 * user's yes except in the mode that runs everything ({@link Agents} sets that).
 *
 * <p>What is checked. The user approves one URL. The HTTP client never follows a redirect by
 * itself: the tool follows at most {@value WebPages#MAX_REDIRECTS}, and each hop must (1) be http
 * or https with a host, (2) not go from https down to http, (3) carry no user name or password, (4)
 * not lead from an address whose host is public to one whose host resolves to a loopback,
 * link-local, site-local (private), any-local or IPv6 unique local address, and (5) be the approved
 * URL's own host and port (compared without case) or the http to https upgrade of it. A redirect to
 * any other host ends the fetch with a plain message that gives the target and says to fetch it
 * with its own {@code web_fetch} call, which the user then sees. A URL the user approved that
 * itself names localhost or a private address is fetched, since they saw it. One deadline ({@code
 * totalTimeout}) covers connecting, headers and body of every hop together.
 *
 * <p>What is not checked. The host name is resolved once by the check and again by the client, so a
 * name whose answer changes between the two (DNS rebinding) is not caught; nothing limits what a
 * public host sends back; the resolution of a redirect target is not under the deadline.
 *
 * <p>A search sends the query, and nothing else of the project, to the chosen engine, and reads at
 * most {@link #MAX_SEARCH_BYTES} of its answer within the same deadline as a fetch. It is asked
 * about as {@code web_fetch} is. The engine's key is read from the secrets store at each search and
 * goes only in that request's header or body.
 *
 * <p>Engine (OOP) whose only state is its two time limits and the search engine in use (set by
 * {@link #searchWith}, read once per call): each call builds its own client and shuts it down, so
 * nothing outlives a call and any thread may call it. It lives beside {@link ProjectTools} rather
 * than in it because it has no project folder and a different permission. The decisions (which
 * address, which type, which redirect, how the result reads) are the pure functions of {@link
 * WebPages} and {@link HtmlText}.
 */
public final class WebTools {

  /**
   * The most bytes of a body read; a longer body is cut there and the rest never leaves the socket.
   */
  static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

  /** The most bytes of an error page read, for the start of it shown with the status. */
  private static final int MAX_ERROR_BYTES = 64 * 1024;

  /** The most bytes of a search engine's answer read. */
  static final int MAX_SEARCH_BYTES = 1024 * 1024;

  private static final String SEARCH_AGENT = "Mozilla/5.0 (compatible; Lotuspad/0.1; web_search)";

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
  private static final Duration TOTAL_TIMEOUT = Duration.ofSeconds(30);
  private static final String USER_AGENT = "Lotuspad/0.1 (coding agent; web_fetch)";
  private static final String ACCEPT =
      "text/html,text/plain,application/json,application/xml;q=0.9,*/*;q=0.1";

  private final Duration connectTimeout;
  private final Duration totalTimeout;
  private final UnaryOperator<URI> route;

  /** The engine searches go to and how its key is found, swapped whole. */
  private record Engine(Search search, Function<Search, Optional<String>> keys) {}

  private volatile Engine engine = new Engine(Search.DUCKDUCKGO, s -> Optional.empty());

  WebTools() {
    this(CONNECT_TIMEOUT, TOTAL_TIMEOUT);
  }

  /**
   * A tool that gives up connecting after {@code connectTimeout} and the whole request after {@code
   * totalTimeout}.
   */
  WebTools(Duration connectTimeout, Duration totalTimeout) {
    this(connectTimeout, totalTimeout, UnaryOperator.identity());
  }

  /** As above, each search engine's address sent where {@code route} says: for tests. */
  WebTools(Duration connectTimeout, Duration totalTimeout, UnaryOperator<URI> route) {
    this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
    this.totalTimeout = Objects.requireNonNull(totalTimeout, "totalTimeout");
    this.route = Objects.requireNonNull(route, "route");
  }

  /** Searches go to {@code search} from now on, with the key {@code keys} gives for it. */
  void searchWith(Search search, Function<Search, Optional<String>> keys) {
    engine =
        new Engine(Objects.requireNonNull(search, "search"), Objects.requireNonNull(keys, "keys"));
  }

  @Tool(
      converter = PlainText.class,
      name = "web_search",
      description =
          "Search the web and get a short ranked list of results: each with its title, address"
              + " and a snippet. Use it for what you do not know or what may have changed since"
              + " you learned it: a library's current API or version, an error message, release"
              + " notes, documentation to read next with web_fetch. Write the query as you would"
              + " in a search box. Only the query leaves the machine; the user may be asked to"
              + " allow each search.")
  public String webSearch(
      @ToolParam(name = "query", description = "What to search for") String query,
      @ToolParam(
              name = "count",
              description = "How many results (default 8, at most 20)",
              required = false)
          Integer count) {
    var q = Searches.query(query);
    if (q.isEmpty()) {
      return "Error: the query is empty";
    }
    var now = engine;
    var search = now.search();
    var key = search.keyed() ? now.keys().apply(search).orElse("").strip() : "";
    if (search.keyed() && key.isEmpty()) {
      return "Error: no "
          + search.label()
          + " key is set. The user can enter one in Settings › Agent, or choose DuckDuckGo there,"
          + " which needs none.";
    }
    int n = Searches.count(count);
    var request = Searches.request(search, q, n, key);
    var uri = route.apply(request.uri());
    try {
      return search(search, q, n, request, uri);
    } catch (IOException | IllegalArgumentException e) {
      return "Error: " + WebPages.describe(e, uri);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "Error: the search was stopped";
    }
  }

  private String search(Search search, String query, int count, Searches.Request request, URI uri)
      throws IOException, InterruptedException {
    long deadline = System.nanoTime() + totalTimeout.toNanos();
    var client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    try {
      var b = HttpRequest.newBuilder(uri).timeout(totalTimeout).header("User-Agent", SEARCH_AGENT);
      request.headers().forEach(b::header);
      b.method(
          request.method(),
          request.body().isEmpty()
              ? HttpRequest.BodyPublishers.noBody()
              : HttpRequest.BodyPublishers.ofString(request.body(), StandardCharsets.UTF_8));
      var response = client.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
      try (var in = response.body()) {
        int status = response.statusCode();
        var body = readCapped(in, MAX_SEARCH_BYTES, deadline);
        var text = new String(body.bytes(), StandardCharsets.UTF_8);
        if (search == Search.DUCKDUCKGO && status == 202) {
          return Searches.emptyDuckDuckGo(query);
        }
        if (status != 200) {
          return "Error: "
              + search.label()
              + " answered HTTP status "
              + status
              + (status == 401 || status == 403
                  ? "; the key was refused. The user can check it in Settings › Agent."
                  : status == 429 ? "; too many searches, try again later." : "")
              + (search.keyed() ? "" : " " + WebPages.shorten(HtmlText.toText(text).strip(), 300));
        }
        var hits = Searches.parse(search, text);
        if (hits.isEmpty() && search == Search.DUCKDUCKGO) {
          return Searches.emptyDuckDuckGo(query);
        }
        return Searches.render(query, search, hits, count);
      }
    } finally {
      client.shutdownNow();
    }
  }

  @Tool(
      converter = PlainText.class,
      name = "web_fetch",
      description =
          "Fetch a web page or API response over http or https and return it as text: HTML becomes"
              + " readable text with its links, JSON, XML and plain text come as they are. Use it"
              + " for pages the user points to or that the task clearly needs, such as"
              + " documentation, an API reference or an issue. One GET request, no login or"
              + " cookies; other content types are refused. Redirects are followed (at most 5) only"
              + " within the same host and port, or from http to https on it; a redirect to another"
              + " host is not followed: the result names it, and you fetch it with its own"
              + " web_fetch call, which the user is asked to approve. Redirects to local or private"
              + " network addresses are refused. DNS rebinding is not guarded against. The user is"
              + " asked before each fetch unless they allow everything. The result starts with the"
              + " final URL, status and content type.")
  public String webFetch(
      @ToolParam(name = "url", description = "An absolute http or https address") String url,
      @ToolParam(
              name = "max_chars",
              description =
                  "Most characters of text to return" + " (default 20000, at most 100000)",
              required = false)
          Integer maxChars) {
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

  /**
   * One GET, then each redirect by hand: every hop is decided by {@link WebPages#redirect} and gets
   * only the time left of the one deadline that covers connecting, headers and body of all hops
   * together.
   */
  private String fetch(URI approved, int limit) throws IOException, InterruptedException {
    long deadline = System.nanoTime() + totalTimeout.toNanos();
    var client =
        HttpClient.newBuilder()
            .connectTimeout(connectTimeout)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    try {
      var uri = approved;
      for (int followed = 0; ; followed++) {
        long left = deadline - System.nanoTime();
        if (left <= 0) {
          throw new HttpTimeoutException("the request ran out of time");
        }
        var request =
            HttpRequest.newBuilder(uri)
                .timeout(Duration.ofNanos(left))
                .header("User-Agent", USER_AGENT)
                .header("Accept", ACCEPT)
                .GET()
                .build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var in = response.body()) {
          int status = response.statusCode();
          var location = response.headers().firstValue("location").orElse("");
          if (!WebPages.isRedirect(status)) {
            return answer(response, uri, in, limit, deadline);
          }
          if (followed == WebPages.MAX_REDIRECTS) {
            return "Error: too many redirects: more than "
                + WebPages.MAX_REDIRECTS
                + ", the last from "
                + uri
                + " to "
                + WebPages.shorten(location, 300);
          }
          switch (WebPages.redirect(approved, uri, status, location, WebTools::resolvesToPrivate)) {
            case WebPages.Hop.End end -> {
              return end.result();
            }
            case WebPages.Hop.Follow next -> uri = next.uri();
          }
        }
      }
    } finally {
      client.shutdownNow();
    }
  }

  /**
   * Whether any address the name resolves to is loopback, link-local, private or any-local; false
   * when it does not resolve.
   */
  private static boolean resolvesToPrivate(String host) {
    try {
      for (var address : InetAddress.getAllByName(host)) {
        if (WebPages.isPrivate(address)) {
          return true;
        }
      }
    } catch (UnknownHostException e) {
      return false;
    }
    return false;
  }

  private static String answer(
      HttpResponse<InputStream> response, URI url, InputStream in, int limit, long deadline)
      throws IOException, InterruptedException {
    int status = response.statusCode();
    var type = response.headers().firstValue("content-type").orElse("");
    if (status >= 300 && status < 400) {
      return WebPages.unfollowed(url, status, response.headers().firstValue("location").orElse(""));
    }
    if (status >= 400) {
      var snippet =
          WebPages.isText(type)
              ? WebPages.textOf(type, readCapped(in, MAX_ERROR_BYTES, deadline).bytes(), true)
              : "";
      return WebPages.httpError(url, status, snippet);
    }
    if (!type.isEmpty() && !WebPages.isText(type)) {
      return WebPages.refused(
          type, response.headers().firstValueAsLong("content-length").orElse(-1));
    }
    var body = readCapped(in, MAX_BODY_BYTES, deadline);
    if (type.isEmpty() && body.bytes().length > 0) {
      return WebPages.refused(type, body.cut() ? -1 : body.bytes().length);
    }
    return WebPages.page(
        url,
        status,
        type,
        WebPages.textOf(type, body.bytes(), body.cut()),
        body.cut(),
        limit,
        MAX_BODY_BYTES);
  }

  /** What was read of a body: its bytes, and whether the body went on past them. */
  record Body(byte[] bytes, boolean cut) {}

  /**
   * At most {@code cap} bytes of {@code in}: one more is read to learn whether the body went on, no
   * more.
   */
  static Body readCapped(InputStream in, int cap) throws IOException {
    var bytes = in.readNBytes(cap + 1);
    return bytes.length > cap ? new Body(Arrays.copyOf(bytes, cap), true) : new Body(bytes, false);
  }

  /**
   * {@link #readCapped(InputStream, int)} under the whole request's {@code deadline} ({@link
   * System#nanoTime}): a watchdog closes the stream when it passes, which turns a server that
   * stalls mid-body into a timeout.
   */
  private static Body readCapped(InputStream in, int cap, long deadline)
      throws IOException, InterruptedException {
    var expired = new AtomicBoolean();
    var watchdog =
        Thread.ofVirtual()
            .start(() -> {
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
