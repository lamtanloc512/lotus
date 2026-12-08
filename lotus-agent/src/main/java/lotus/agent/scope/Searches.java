package lotus.agent.scope;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import lotus.agent.scope.AgentSettings.Search;

/**
 * The decisions of {@code web_search}: the request each engine takes, how each engine's answer
 * reads as a ranked list, and how that list reads to the model. Pure (FP core): no network, no
 * clock; {@link WebTools} sends the request and hands back the body.
 *
 * <p>Laws ({@code SearchesLawsTest}): a DuckDuckGo results page, a Brave answer and a Tavily answer
 * made from a list of hits each read back as that list; the text {@link #render} gives is never
 * longer than {@link #bound} of its count, and lists at most that many hits; reading a DuckDuckGo
 * page takes time in proportion to its length, whatever it holds.
 */
final class Searches {

  private Searches() {}

  /** How many hits a search gives when the model names no count. */
  static final int DEFAULT_COUNT = 8;

  /** The most hits one search gives. */
  static final int MAX_COUNT = 20;

  /** The most characters of a hit's title, address and snippet shown. */
  static final int MAX_TITLE = 200;

  static final int MAX_URL = 500;
  static final int MAX_SNIPPET = 400;

  private static final int MAX_QUERY = 400;
  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * One result.
   *
   * @param title the page's title
   * @param url its address
   * @param snippet what the engine quotes of it, or {@code ""}
   */
  record Hit(String title, String url, String snippet) {
    Hit {
      Objects.requireNonNull(title, "title");
      Objects.requireNonNull(url, "url");
      Objects.requireNonNull(snippet, "snippet");
    }
  }

  /**
   * What to send: one GET or POST to {@code uri} with {@code headers} and, for a POST, {@code
   * body}. The key goes in its header or body only here; nothing else holds it.
   */
  record Request(URI uri, String method, Map<String, String> headers, String body) {
    Request {
      Objects.requireNonNull(uri, "uri");
      Objects.requireNonNull(method, "method");
      headers = Map.copyOf(headers);
      Objects.requireNonNull(body, "body");
    }
  }

  /** The count asked for, within 1 and {@link #MAX_COUNT}; {@link #DEFAULT_COUNT} for none. */
  static int count(Integer asked) {
    return asked == null ? DEFAULT_COUNT : Math.clamp(asked, 1, MAX_COUNT);
  }

  /** {@code query} as sent: on one line, cut at 400 characters; empty when blank. */
  static String query(String query) {
    var q = query == null ? "" : query.strip().replaceAll("\\s+", " ");
    return q.length() > MAX_QUERY ? q.substring(0, MAX_QUERY) : q;
  }

  /**
   * The request {@code engine} takes for {@code query}, for {@code count} hits, with {@code key}.
   */
  static Request request(Search engine, String query, int count, String key) {
    var q = URLEncoder.encode(query, StandardCharsets.UTF_8);
    return switch (engine) {
      case DUCKDUCKGO ->
          new Request(
              URI.create("https://html.duckduckgo.com/html/?q=" + q),
              "GET",
              Map.of("Accept", "text/html"),
              "");
      case BRAVE ->
          new Request(
              URI.create(
                  "https://api.search.brave.com/res/v1/web/search?q=" + q + "&count=" + count),
              "GET",
              Map.of("Accept", "application/json", "X-Subscription-Token", key),
              "");
      case TAVILY -> {
        var body = new LinkedHashMap<String, Object>();
        body.put("query", query);
        body.put("max_results", count);
        try {
          yield new Request(
              URI.create("https://api.tavily.com/search"),
              "POST",
              Map.of(
                  "Accept",
                  "application/json",
                  "Content-Type",
                  "application/json",
                  "Authorization",
                  "Bearer " + key),
              JSON.writeValueAsString(body));
        } catch (JsonProcessingException e) {
          throw new IllegalStateException(e);
        }
      }
    };
  }

  /** The hits in {@code body}, an answer of {@code engine}, best first. */
  static List<Hit> parse(Search engine, String body) {
    return switch (engine) {
      case DUCKDUCKGO -> duckDuckGo(body);
      case BRAVE -> json(body, "/web/results", "description", Searches::text);
      case TAVILY -> json(body, "/results", "content", Searches::line);
    };
  }

  /**
   * The results of DuckDuckGo's HTML page: each {@code result__a} link with the {@code
   * result__snippet} after it, the address taken out of DuckDuckGo's redirect ({@code uddg}). Ads,
   * which lead back to DuckDuckGo, and links that are not http or https are left out.
   */
  static List<Hit> duckDuckGo(String html) {
    var out = new ArrayList<Hit>();
    var gts = new Ahead(html, ">");
    var closeA = new Ahead(html, "</a>");
    var closeDiv = new Ahead(html, "</div>");
    String title = null;
    String url = null;
    String snippet = "";
    int at = 0;
    while (true) {
      int lt = html.indexOf('<', at);
      int gt = lt < 0 ? -1 : gts.from(lt);
      if (gt < 0) {
        break;
      }
      at = gt + 1;
      var tag = html.substring(lt, gt);
      if (!tag.contains("result__")) {
        continue;
      }
      if (isLink(tag) && isClass(tag, "result__a")) {
        int end = closeA.from(gt);
        if (end < 0) {
          break;
        }
        add(out, title, url, snippet);
        title = text(html.substring(gt + 1, end));
        url = target(attribute(tag, "href")).orElse(null);
        snippet = "";
        at = end + 4;
      } else if (isClass(tag, "result__snippet")) {
        int a = closeA.from(gt);
        int div = closeDiv.from(gt);
        int end = a < 0 ? div : div < 0 ? a : Math.min(a, div);
        if (end < 0) {
          break;
        }
        if (title != null && snippet.isEmpty()) {
          snippet = text(html.substring(gt + 1, end));
        }
        at = end;
      }
    }
    add(out, title, url, snippet);
    return List.copyOf(out);
  }

  private static boolean isLink(String tag) {
    return tag.length() > 2
        && tag.regionMatches(true, 0, "<a", 0, 2)
        && Character.isWhitespace(tag.charAt(2));
  }

  private static void add(List<Hit> out, String title, String url, String snippet) {
    if (title != null && url != null && !title.isEmpty()) {
      out.add(new Hit(title, url, snippet));
    }
  }

  /**
   * The next place of one needle at or after a position, for positions that never go back: a search
   * runs again only when the position passes the last place found, so a whole page costs one pass
   * per needle.
   */
  private static final class Ahead {
    private final String text;
    private final String needle;
    private int found = -2;

    Ahead(String text, String needle) {
      this.text = text;
      this.needle = needle;
    }

    int from(int at) {
      if (found == -2 || found >= 0 && found < at) {
        found = text.indexOf(needle, at);
      }
      return found;
    }
  }

  private static boolean isClass(String tag, String name) {
    var classes = attribute(tag, "class");
    for (var c : classes.split("\\s+")) {
      if (c.equals(name)) {
        return true;
      }
    }
    return false;
  }

  /** An attribute's value in a start tag, its entities decoded; {@code ""} when it is not there. */
  private static String attribute(String tag, String name) {
    var lower = tag.toLowerCase(Locale.ROOT);
    int at = 0;
    while (true) {
      int i = lower.indexOf(name + "=", at);
      if (i < 0) {
        return "";
      }
      at = i + 1;
      if (i > 0 && !Character.isWhitespace(lower.charAt(i - 1))) {
        continue;
      }
      int v = i + name.length() + 1;
      if (v >= tag.length()) {
        return "";
      }
      char q = tag.charAt(v);
      if (q == '"' || q == '\'') {
        int e = tag.indexOf(q, v + 1);
        return HtmlText.decode(tag.substring(v + 1, e < 0 ? tag.length() : e));
      }
      int e = v;
      while (e < tag.length() && !Character.isWhitespace(tag.charAt(e)) && tag.charAt(e) != '>') {
        e++;
      }
      return HtmlText.decode(tag.substring(v, e));
    }
  }

  /** The address a DuckDuckGo link leads to: its {@code uddg} parameter, or itself. */
  static Optional<String> target(String href) {
    var h = href.strip();
    if (h.startsWith("//")) {
      h = "https:" + h;
    }
    try {
      var uri = URI.create(h);
      var host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      if (host.equals("duckduckgo.com") || host.endsWith(".duckduckgo.com")) {
        var query = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        for (var pair : query.split("&")) {
          if (pair.startsWith("uddg=")) {
            h = URLDecoder.decode(pair.substring(5), StandardCharsets.UTF_8);
            return web(h);
          }
        }
        return Optional.empty();
      }
      return web(h);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Optional<String> web(String url) {
    try {
      var uri = URI.create(url.strip());
      var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      return (scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null
          ? Optional.of(url.strip())
          : Optional.empty();
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /**
   * Markup as one line of text: tags dropped, entities decoded, white space collapsed. A {@code <}
   * with no {@code >} after it is kept as text. Linear in the markup's length.
   */
  private static String text(String markup) {
    var out = new StringBuilder(markup.length());
    int at = 0;
    while (at < markup.length()) {
      int lt = markup.indexOf('<', at);
      int gt = lt < 0 ? -1 : markup.indexOf('>', lt);
      if (gt < 0) {
        out.append(markup, at, markup.length());
        break;
      }
      out.append(markup, at, lt);
      at = gt + 1;
    }
    return HtmlText.decode(out.toString()).strip().replaceAll("\\s+", " ");
  }

  private static String line(String text) {
    return text.strip().replaceAll("\\s+", " ");
  }

  /**
   * The hits of a JSON answer: the array at {@code pointer}, each with its snippet in {@code
   * snippet}, its title and snippet read by {@code read} (Brave marks words up, Tavily does not).
   */
  private static List<Hit> json(
      String body, String pointer, String snippet, UnaryOperator<String> read) {
    JsonNode root;
    try {
      root = JSON.readTree(body);
    } catch (JsonProcessingException e) {
      return List.of();
    }
    if (root == null) {
      return List.of();
    }
    var out = new ArrayList<Hit>();
    for (var r : root.at(pointer)) {
      var url = web(r.path("url").asText(""));
      var title = read.apply(r.path("title").asText(""));
      if (url.isPresent()) {
        out.add(
            new Hit(
                title.isEmpty() ? url.get() : title,
                url.get(),
                read.apply(r.path(snippet).asText(""))));
      }
    }
    return List.copyOf(out);
  }

  /** The most characters {@link #render} gives for {@code count} hits, whatever they hold. */
  static int bound(int count) {
    return 120 + MAX_QUERY + count * (MAX_TITLE + MAX_URL + MAX_SNIPPET + 20);
  }

  /**
   * The hits as the model reads them: a heading with the query and engine, then at most {@code
   * count} hits numbered by rank, each with its title, address and snippet cut to their limits.
   */
  static String render(String query, Search engine, List<Hit> hits, int count) {
    var shown = hits.subList(0, Math.min(hits.size(), count));
    var out = new StringBuilder();
    out.append("Web search for \"")
        .append(query)
        .append("\" (")
        .append(engine.label())
        .append("): ");
    if (shown.isEmpty()) {
      out.append("no results.\n");
      return out.toString();
    }
    out.append(shown.size()).append(shown.size() == 1 ? " result" : " results").append(".\n");
    for (int i = 0; i < shown.size(); i++) {
      var h = shown.get(i);
      out.append('\n').append(i + 1).append(". ").append(cut(h.title(), MAX_TITLE)).append('\n');
      out.append("   ").append(cut(h.url(), MAX_URL)).append('\n');
      if (!h.snippet().isEmpty()) {
        out.append("   ").append(cut(h.snippet(), MAX_SNIPPET)).append('\n');
      }
    }
    out.append("\nRead a result with web_fetch when its snippet is not enough.\n");
    return out.toString();
  }

  private static String cut(String s, int max) {
    return s.length() <= max ? s : s.substring(0, max - 1) + "…";
  }

  /**
   * What the model reads when DuckDuckGo gave a page with no results: it may be refusing automated
   * searches for a while.
   */
  static String emptyDuckDuckGo(String query) {
    return "Web search for \""
        + query
        + "\" (DuckDuckGo): no results. DuckDuckGo may be refusing automated searches for a"
        + " while; try other words, or the user can set a Brave Search or Tavily key in Settings ›"
        + " Agent.\n";
  }
}
