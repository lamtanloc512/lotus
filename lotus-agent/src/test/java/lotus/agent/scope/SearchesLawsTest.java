package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import lotus.agent.scope.AgentSettings.Search;
import lotus.agent.scope.Searches.Hit;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** Laws of {@link Searches}: each engine's answer reads back as its hits; the result is bounded. */
class SearchesLawsTest {

  private static final ObjectMapper JSON = new ObjectMapper();

  /** One line of text as an engine gives it: trimmed, single spaces, never empty. */
  @Provide
  Arbitrary<String> words() {
    return Arbitraries.strings()
        .withChars("abcXYZ019 &<>\"'é€/?=#")
        .ofMinLength(1)
        .ofMaxLength(60)
        .map(s -> s.strip().replaceAll("\\s+", " "))
        .filter(s -> !s.isEmpty());
  }

  @Provide
  Arbitrary<String> urls() {
    return Combinators.combine(
            Arbitraries.of("http", "https"),
            Arbitraries.strings().withChars("abc").ofMinLength(1).ofMaxLength(8),
            Arbitraries.strings().withChars("abc-_/%20é").ofMaxLength(20),
            Arbitraries.strings().withChars("ab=&").ofMaxLength(8))
        .as((scheme, host, path, query) ->
            scheme
                + "://"
                + host
                + ".example/"
                + path.replace("%", "%25")
                + (query.isEmpty() ? "" : "?" + query));
  }

  @Provide
  Arbitrary<List<Hit>> hits() {
    return Combinators.combine(words(), urls(), words().injectNull(0.2))
        .as((t, u, s) -> new Hit(t, u, s == null ? "" : s))
        .list()
        .ofMaxSize(12);
  }

  private static String escape(String s) {
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#x27;");
  }

  /** A results page laid out as DuckDuckGo's HTML endpoint lays it out. */
  static String duckDuckGoPage(List<Hit> hits) {
    var out = new StringBuilder("<html><body><div id=\"links\" class=\"results\">\n");
    out.append(
        "<div class=\"result result--ad\"><h2 class=\"result__title\"><a rel=\"nofollow\""
            + " class=\"result__a\" href=\"https://duckduckgo.com/y.js?ad_domain=x\">An ad</a>"
            + "</h2><a class=\"result__snippet\" href=\"#\">buy</a></div>\n");
    for (var h : hits) {
      var href =
          "//duckduckgo.com/l/?uddg="
              + URLEncoder.encode(h.url(), StandardCharsets.UTF_8)
              + "&amp;rut=abc";
      out.append("<div class=\"result results_links web-result \">\n")
          .append(
              " <h2 class=\"result__title\">\n  <a rel=\"nofollow\" class=\"result__a\" href=\"")
          .append(href)
          .append("\">")
          .append(escape(h.title()))
          .append("</a>\n </h2>\n <a class=\"result__url\" href=\"")
          .append(href)
          .append("\">x</a>\n");
      if (!h.snippet().isEmpty()) {
        out.append(" <a class=\"result__snippet\" href=\"")
            .append(href)
            .append("\"><b>")
            .append(escape(h.snippet()))
            .append("</b></a>\n");
      }
      out.append("</div>\n");
    }
    return out.append("</div></body></html>\n").toString();
  }

  private static String jsonAnswer(List<Hit> hits, boolean brave) {
    var root = JsonNodeFactory.instance.objectNode();
    var results = brave ? root.putObject("web").putArray("results") : root.putArray("results");
    for (var h : hits) {
      var r = results.addObject();
      r.put("title", brave ? escape(h.title()) : h.title());
      r.put("url", h.url());
      r.put(brave ? "description" : "content", brave ? escape(h.snippet()) : h.snippet());
    }
    return root.toString();
  }

  /** Law: a DuckDuckGo page made from hits reads back as those hits, the ad left out. */
  @Property
  void aDuckDuckGoPageReadsBackAsItsHits(@ForAll("hits") List<Hit> hits) {
    assertThat(Searches.parse(Search.DUCKDUCKGO, duckDuckGoPage(hits))).isEqualTo(hits);
  }

  /** Law: a Brave answer made from hits reads back as those hits. */
  @Property
  void aBraveAnswerReadsBackAsItsHits(@ForAll("hits") List<Hit> hits) {
    assertThat(Searches.parse(Search.BRAVE, jsonAnswer(hits, true))).isEqualTo(hits);
  }

  /** Law: a Tavily answer made from hits reads back as those hits. */
  @Property
  void aTavilyAnswerReadsBackAsItsHits(@ForAll("hits") List<Hit> hits) {
    assertThat(Searches.parse(Search.TAVILY, jsonAnswer(hits, false))).isEqualTo(hits);
  }

  /** Law: the result is bounded by its count, and lists no more hits than asked. */
  @Property
  void theResultIsBounded(
      @ForAll("hits") List<Hit> hits,
      @ForAll Search engine,
      @ForAll String query,
      @ForAll Integer asked) {
    int count = Searches.count(asked);
    var long1 =
        hits.stream()
            .map(h -> new Hit(h.title().repeat(20), h.url(), h.snippet().repeat(30)))
            .toList();
    var text = Searches.render(Searches.query(query), engine, long1, count);
    assertThat(text.length()).isLessThanOrEqualTo(Searches.bound(count));
    assertThat(text.lines().filter(l -> l.matches("\\d+\\. .*")).count())
        .isLessThanOrEqualTo(Math.min(count, hits.size()));
    assertThat(count).isBetween(1, Searches.MAX_COUNT);
  }

  /** Law: anything that is not JSON, or not an engine's answer, reads as no hits. */
  @Property
  void garbageReadsAsNoHits(@ForAll String body, @ForAll Search engine) {
    if (engine == Search.DUCKDUCKGO && body.contains("result__a")) {
      return;
    }
    assertThat(Searches.parse(engine, body)).isEmpty();
  }

  private static String fixture(String name) throws IOException {
    try (var in = Objects.requireNonNull(SearchesLawsTest.class.getResourceAsStream(name))) {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  @Example
  void aSavedDuckDuckGoPageReadsAsTenHits() throws IOException {
    var hits = Searches.parse(Search.DUCKDUCKGO, fixture("ddg-java-records.html"));
    assertThat(hits).hasSize(10);
    assertThat(hits.getFirst())
        .isEqualTo(
            new Hit(
                "Java Record Keyword - Baeldung",
                "https://www.baeldung.com/java-record-keyword",
                "Records are immutable data classes with compiler-generated methods. Introduced in"
                    + " Java 14."));
    assertThat(hits.get(4).title()).isEqualTo("Record (Java SE 17 & JDK 17) - Oracle");
    assertThat(hits.get(8).title()).contains("You're Not");
    assertThat(hits).allSatisfy(h -> assertThat(h.url()).startsWith("https://"));
  }

  @Example
  void aSavedBraveAnswerReadsAsItsWebResults() throws IOException {
    assertThat(Searches.parse(Search.BRAVE, fixture("brave-java-records.json")))
        .containsExactly(
            new Hit(
                "Record Classes - Oracle Help Center",
                "https://docs.oracle.com/en/java/javase/21/language/records.html",
                "Record classes, which are a special kind of class, help to model plain data"
                    + " aggregates with less ceremony than normal classes."),
            new Hit(
                "Java Record Keyword | Baeldung",
                "https://www.baeldung.com/java-record-keyword",
                "Records are immutable data classes that require only the type and name of fields"
                    + " & nothing else."));
  }

  @Example
  void aSavedTavilyAnswerReadsAsItsResults() throws IOException {
    assertThat(Searches.parse(Search.TAVILY, fixture("tavily-java-records.json")))
        .extracting(Hit::title)
        .containsExactly("JEP 395: Records", "Java Record Keyword | Baeldung");
  }

  @Example
  void theResultReadsAsARankedList() {
    var text =
        Searches.render(
            "java records",
            Search.BRAVE,
            List.of(
                new Hit("JEP 395", "https://openjdk.org/jeps/395", "Records."),
                new Hit("B", "https://b.example/", "")),
            8);
    assertThat(text)
        .isEqualTo(
            "Web search for \"java records\" (Brave Search): 2 results.\n\n"
                + "1. JEP 395\n   https://openjdk.org/jeps/395\n   Records.\n\n"
                + "2. B\n   https://b.example/\n\n"
                + "Read a result with web_fetch when its snippet is not enough.\n");
  }

  @Example
  void eachEngineIsAskedItsOwnWay() throws IOException {
    var ddg = Searches.request(Search.DUCKDUCKGO, "a b&c", 5, "");
    assertThat(ddg.uri().toString()).isEqualTo("https://html.duckduckgo.com/html/?q=a+b%26c");
    assertThat(ddg.headers()).doesNotContainKeys("X-Subscription-Token", "Authorization");
    var brave = Searches.request(Search.BRAVE, "a b", 5, "k1");
    assertThat(brave.uri().toString())
        .isEqualTo("https://api.search.brave.com/res/v1/web/search?q=a+b&count=5");
    assertThat(brave.headers()).containsEntry("X-Subscription-Token", "k1");
    var tavily = Searches.request(Search.TAVILY, "a \"b\"", 3, "k2");
    assertThat(tavily.method()).isEqualTo("POST");
    assertThat(tavily.headers()).containsEntry("Authorization", "Bearer k2");
    assertThat(JSON.readTree(tavily.body()).path("query").asText()).isEqualTo("a \"b\"");
    assertThat(JSON.readTree(tavily.body()).path("max_results").asInt()).isEqualTo(3);
    assertThat(tavily.body()).doesNotContain("k2");
  }

  /** Pages of about a megabyte built to make a parser that looks back or ahead per mark slow. */
  private static List<String> hostilePages() {
    int n = 1 << 20;
    var link = "<a class=\"result__a\" href=\"https://a.example/\">";
    return List.of(
        "result__a ".repeat(n / 10),
        link.repeat(n / link.length()),
        link + "t</a>" + "<a class=\"result__snippet\">".repeat(n / 30),
        link + "<".repeat(n) + "</a>",
        link + "t</a><a class=\"result__snippet\">" + "<b".repeat(n / 2) + "</a>",
        "<".repeat(n),
        "<a class=result__a ".repeat(n / 19));
  }

  /** Reading DuckDuckGo's page costs time in proportion to its length, whatever it holds. */
  @Example
  void aMegabytePageParsesWellUnderATenthOfASecond() {
    for (var page : hostilePages()) {
      Searches.duckDuckGo(page);
      long best = Long.MAX_VALUE;
      for (int i = 0; i < 3; i++) {
        long t = System.nanoTime();
        Searches.duckDuckGo(page);
        best = Math.min(best, System.nanoTime() - t);
      }
      assertThat(best / 1_000_000).as("ms for a page of %d chars", page.length()).isLessThan(50);
    }
  }
}
