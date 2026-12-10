package lotus.studio.infrastructure.extensions;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import lotus.api.Result;
import lotus.studio.application.Performer;
import lotus.studio.application.extensions.SearchGallery;
import lotus.studio.domain.extensions.ExtensionManifest;
import lotus.studio.domain.extensions.Listing;
import lotus.studio.domain.extensions.Registry;

/**
 * The Open VSX registry over HTTPS: searches it for colour themes (performs {@link SearchGallery})
 * and downloads a listing's package, checked against the registry's SHA-256 and capped in size. The
 * addresses are built by {@link #searchUri} and {@link #file}, tested apart from the network, as is
 * the rest through a {@link Transport} of the test's own.
 *
 * <p>Engine (OOP shell): talks to the network; remembers, bounded, which versions give a colour
 * theme, since a version's package never changes.
 */
@Singleton
public final class OpenVsx implements Performer<SearchGallery> {

  /** Open VSX itself. */
  static final URI HOME = URI.create("https://open-vsx.org");

  /** The largest package downloaded. */
  static final long LIMIT = 64L << 20;

  /** The largest text answer read. */
  static final int TEXT_LIMIT = 4 << 20;

  /** How many versions are remembered as giving a colour theme or not. */
  static final int KNOWN = 512;

  /** How the registry is reached: text answers and downloads. */
  interface Transport {

    /** The text at {@code uri}, at most {@link #TEXT_LIMIT} bytes. */
    String text(URI uri) throws IOException, InterruptedException;

    /**
     * Writes what is at {@code uri} to the new file {@code to}.
     *
     * @throws TooLarge past {@code limit} bytes
     */
    void download(URI uri, Path to, long limit) throws IOException, InterruptedException;
  }

  /** A download larger than its limit. */
  static final class TooLarge extends IOException {
    private static final long serialVersionUID = 1L;

    TooLarge(String message) {
      super(message);
    }
  }

  private final URI home;
  private final Transport transport;
  private final Map<String, Boolean> known =
      new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
          return size() > KNOWN;
        }
      };

  public OpenVsx() {
    this(HOME, new Https());
  }

  OpenVsx(URI home, Transport transport) {
    if (!"https".equalsIgnoreCase(home.getScheme())) {
      throw new IllegalArgumentException("not an https registry: " + home);
    }
    this.home = home;
    this.transport = Objects.requireNonNull(transport, "transport");
  }

  @Override
  public Class<SearchGallery> performs() {
    return SearchGallery.class;
  }

  @Override
  public List<Listing> perform(SearchGallery request) throws IOException, InterruptedException {
    return switch (Registry.listings(transport.text(searchUri(home, request.query())))) {
      case Result.Ok<List<Listing>>(var found) -> colourThemes(found);
      case Result.Err<List<Listing>>(var why) -> throw new IOException(why);
    };
  }

  /**
   * Downloads {@code listing} into the empty folder {@code dir} as a {@code .vsix}, after checking
   * that it gives a colour theme, and checks its SHA-256 against the registry's.
   *
   * @throws IOException when it cannot be fetched, gives no colour theme, is larger than {@link
   *     #LIMIT}, or its digest is not the registry's
   */
  Path fetch(Listing listing, Path dir) throws IOException, InterruptedException {
    var manifest = ExtensionManifest.vscode(transport.text(file(home, listing, "package.json")));
    switch (manifest) {
      case Result.Err<ExtensionManifest>(var why) ->
          throw new IOException(listing.title() + ": " + why);
      case Result.Ok<ExtensionManifest>(var m) -> {
        if (m.themes().isEmpty()) {
          throw new IOException(listing.title() + " gives no colour theme");
        }
      }
    }
    var sha = listing.packageFile().replaceAll("\\.vsix$", ".sha256");
    var expected =
        Registry.digest(transport.text(file(home, listing, sha)))
            .orElseThrow(
                () -> new IOException("the registry gives no SHA-256 for " + listing.title()));
    var vsix = dir.resolve(listing.id() + "-" + listing.version() + ".vsix");
    try {
      transport.download(file(home, listing, listing.packageFile()), vsix, LIMIT);
    } catch (TooLarge e) {
      throw new IOException(listing.title() + " is larger than a theme should be", e);
    }
    if (Files.size(vsix) > LIMIT) {
      throw new IOException(listing.title() + " is larger than a theme should be");
    }
    var actual = sha256(vsix);
    if (!actual.equalsIgnoreCase(expected)) {
      throw new IOException(
          "the download of "
              + listing.title()
              + " is not what the registry published (SHA-256 "
              + actual
              + ", expected "
              + expected
              + ")");
    }
    return vsix;
  }

  /**
   * The listings of {@code found} that give a colour theme, in order, each manifest read at once on
   * its own virtual thread unless remembered. One that cannot be read is kept, so a slow answer
   * hides nothing; its install says what is wrong.
   */
  private List<Listing> colourThemes(List<Listing> found) throws IOException, InterruptedException {
    try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      var asked = found.stream().map(l -> pool.submit(() -> givesColourTheme(l))).toList();
      var out = new ArrayList<Listing>();
      for (int i = 0; i < found.size(); i++) {
        if (asked.get(i).get()) {
          out.add(found.get(i));
        }
      }
      return List.copyOf(out);
    } catch (ExecutionException e) {
      throw new IOException(e.getCause());
    }
  }

  private boolean givesColourTheme(Listing listing) {
    var key = listing.id() + "@" + listing.version();
    synchronized (known) {
      var remembered = known.get(key);
      if (remembered != null) {
        return remembered;
      }
    }
    try {
      boolean gives =
          ExtensionManifest.vscode(transport.text(file(home, listing, "package.json")))
              .fold(m -> !m.themes().isEmpty(), e -> false);
      synchronized (known) {
        known.put(key, gives);
      }
      return gives;
    } catch (IOException | RuntimeException e) {
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return true;
    }
  }

  /** The search for colour themes matching {@code query}, most downloaded first. */
  static URI searchUri(URI home, String query) {
    var q = URLEncoder.encode(query == null ? "" : query.strip(), StandardCharsets.UTF_8);
    return home.resolve(
        "/api/-/search?category=Themes&sortBy=downloadCount&sortOrder=desc&size="
            + Registry.PAGE
            + "&query="
            + q);
  }

  /** The address of {@code name}, one of the files of {@code listing}'s version. */
  static URI file(URI home, Listing listing, String name) {
    return home.resolve(
        "/api/"
            + segment(listing.namespace())
            + "/"
            + segment(listing.name())
            + "/"
            + segment(listing.version().toString())
            + "/file/"
            + segment(name));
  }

  private static String segment(String s) {
    return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
  }

  static String sha256(Path file) throws IOException {
    try {
      var md = MessageDigest.getInstance("SHA-256");
      try (var in = Files.newInputStream(file)) {
        var buffer = new byte[1 << 16];
        for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
          md.update(buffer, 0, n);
        }
      }
      return HexFormat.of().formatHex(md.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  /** The registry over the JDK's HTTPS client, answers capped in size. */
  static final class Https implements Transport {

    private final HttpClient client =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(15))
            .build();

    @Override
    public String text(URI uri) throws IOException, InterruptedException {
      var response = client.send(get(uri), HttpResponse.BodyHandlers.ofInputStream());
      try (var in = response.body()) {
        if (response.statusCode() / 100 != 2) {
          throw new IOException(uri.getHost() + " answered " + response.statusCode());
        }
        var bytes = in.readNBytes(TEXT_LIMIT + 1);
        if (bytes.length > TEXT_LIMIT) {
          throw new IOException("the answer from " + uri.getHost() + " is too large");
        }
        return new String(bytes, StandardCharsets.UTF_8);
      }
    }

    @Override
    public void download(URI uri, Path to, long limit) throws IOException, InterruptedException {
      var response = client.send(get(uri), HttpResponse.BodyHandlers.ofInputStream());
      try (var in = response.body();
          var out = Files.newOutputStream(to, StandardOpenOption.CREATE_NEW)) {
        if (response.statusCode() / 100 != 2) {
          throw new IOException(uri.getHost() + " answered " + response.statusCode());
        }
        if (response.headers().firstValueAsLong("content-length").orElse(0) > limit) {
          throw new TooLarge(uri + " is larger than " + limit + " bytes");
        }
        var buffer = new byte[1 << 16];
        long done = 0;
        for (int n = in.read(buffer); n >= 0; n = in.read(buffer)) {
          done += n;
          if (done > limit) {
            throw new TooLarge(uri + " is larger than " + limit + " bytes");
          }
          out.write(buffer, 0, n);
        }
      }
    }

    private static HttpRequest get(URI uri) {
      return HttpRequest.newBuilder(uri)
          .timeout(Duration.ofSeconds(60))
          .header("User-Agent", "lotus-studio")
          .GET()
          .build();
    }
  }
}
