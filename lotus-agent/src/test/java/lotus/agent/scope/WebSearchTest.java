package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import lotus.agent.scope.AgentSettings.Search;
import lotus.agent.scope.Searches.Hit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * {@code web_search} end to end against a server on the loopback address standing in for each
 * engine, and once against DuckDuckGo itself when the machine is online.
 */
class WebSearchTest {

  private HttpServer server;
  private final List<String> seen = new CopyOnWriteArrayList<>();

  private record Answer(int status, String type, String body) {}

  private WebTools tools(Answer answer) throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.createContext(
        "/",
        ex -> {
          seen.add(describe(ex));
          var bytes = answer.body().getBytes(StandardCharsets.UTF_8);
          ex.getResponseHeaders().add("Content-Type", answer.type());
          ex.sendResponseHeaders(answer.status(), bytes.length);
          ex.getResponseBody().write(bytes);
          ex.close();
        });
    server.start();
    int port = server.getAddress().getPort();
    return new WebTools(
        Duration.ofSeconds(5),
        Duration.ofSeconds(5),
        uri ->
            URI.create(
                "http://127.0.0.1:"
                    + port
                    + uri.getRawPath()
                    + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())));
  }

  private static String describe(HttpExchange ex) throws IOException {
    return ex.getRequestMethod()
        + " "
        + ex.getRequestURI()
        + " token="
        + ex.getRequestHeaders().getFirst("X-Subscription-Token")
        + " auth="
        + ex.getRequestHeaders().getFirst("Authorization")
        + " body="
        + new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop(0);
    }
  }

  @Test
  void duckDuckGoNeedsNoKey() throws IOException {
    var page = SearchesLawsTest.duckDuckGoPage(List.of(new Hit("Doc", "https://d.example/", "s")));
    var web = tools(new Answer(200, "text/html", page));
    assertThat(web.webSearch("java  records", null))
        .startsWith("Web search for \"java records\" (DuckDuckGo): 1 result.")
        .contains("1. Doc\n   https://d.example/\n   s\n");
    assertThat(seen).containsExactly("GET /html/?q=java+records token=null auth=null body=");
  }

  @Test
  void braveSendsTheKeptKeyInItsHeader() throws IOException {
    var web =
        tools(
            new Answer(
                200,
                "application/json",
                "{\"web\":{\"results\":[{\"title\":\"T\",\"url\":\"https://t.example/\"}]}}"));
    web.searchWith(
        Search.BRAVE, s -> s == Search.BRAVE ? Optional.of("brave-key") : Optional.empty());
    assertThat(web.webSearch("q", 3)).contains("(Brave Search): 1 result.").contains("1. T\n");
    assertThat(seen)
        .containsExactly("GET /res/v1/web/search?q=q&count=3 token=brave-key auth=null body=");
  }

  @Test
  void tavilySendsTheKeyAsABearer() throws IOException {
    var web = tools(new Answer(200, "application/json", "{\"results\":[]}"));
    web.searchWith(Search.TAVILY, s -> Optional.of("tv-key"));
    assertThat(web.webSearch("q", null)).isEqualTo("Web search for \"q\" (Tavily): no results.\n");
    assertThat(seen)
        .containsExactly(
            "POST /search token=null auth=Bearer tv-key body={\"query\":\"q\",\"max_results\":8}");
  }

  @Test
  void aKeyedEngineWithoutAKeySaysWhereToSetIt() throws IOException {
    var web = tools(new Answer(200, "application/json", "{}"));
    web.searchWith(Search.TAVILY, s -> Optional.empty());
    assertThat(web.webSearch("q", null))
        .isEqualTo(
            "Error: no Tavily key is set. The user can enter one in Settings › Agent, or choose"
                + " DuckDuckGo there, which needs none.");
    assertThat(seen).isEmpty();
  }

  @Test
  void aRefusedKeyIsNamedAndNotEchoed() throws IOException {
    var web = tools(new Answer(401, "application/json", "{\"error\":\"bad token brave-key\"}"));
    web.searchWith(Search.BRAVE, s -> Optional.of("brave-key"));
    assertThat(web.webSearch("q", null))
        .isEqualTo(
            "Error: Brave Search answered HTTP status 401; the key was refused. The user can check"
                + " it in Settings › Agent.")
        .doesNotContain("brave-key");
  }

  @Test
  void aDuckDuckGoPageWithoutResultsSaysItMayBeRefusing() throws IOException {
    var web = tools(new Answer(202, "text/html", "<html>anomaly</html>"));
    assertThat(web.webSearch("q", null)).isEqualTo(Searches.emptyDuckDuckGo("q"));
  }

  @Test
  void anEmptyQueryIsRefused() throws IOException {
    var web = tools(new Answer(200, "text/html", ""));
    assertThat(web.webSearch("  ", null)).isEqualTo("Error: the query is empty");
    assertThat(seen).isEmpty();
  }

  private static boolean online() {
    try (var socket = new Socket()) {
      socket.connect(new InetSocketAddress("html.duckduckgo.com", 443), 3000);
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  /** The real DuckDuckGo: skipped when offline. It may refuse automated searches for a while. */
  @Test
  void duckDuckGoItselfAnswers() {
    assumeTrue(online(), "offline");
    var result = new WebTools().webSearch("openjdk jep 395 records", 5);
    assertThat(result).startsWith("Web search for \"openjdk jep 395 records\" (DuckDuckGo): ");
    if (!result.equals(Searches.emptyDuckDuckGo("openjdk jep 395 records"))) {
      assertThat(result).contains("1. ").contains("https://");
    }
  }
}
