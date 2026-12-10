package lotus.studio.infrastructure.markdown;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import lotus.api.Platform;
import lotus.studio.application.Performer;
import lotus.studio.application.markdown.Browse;

/**
 * Opens a web page in the system's browser: {@code open} on macOS, {@code start} on Windows, {@code
 * xdg-open} on Linux. Only an {@code http} or {@code https} address with a host is opened, so a
 * link in a file never starts anything else. Performs {@link Browse}.
 *
 * <p>Engine (OOP shell): runs a process; holds nothing.
 */
@Singleton
public final class Browser implements Performer<Browse> {

  @Override
  public Class<Browse> performs() {
    return Browse.class;
  }

  @Override
  public Boolean perform(Browse request) throws IOException, InterruptedException {
    var uri = web(request.address());
    var process =
        new ProcessBuilder(command(Platform.current(), uri)).redirectErrorStream(true).start();
    var out =
        new String(process.getInputStream().readNBytes(16 * 1024), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) {
      throw new IOException(out.isEmpty() ? "exit " + process.exitValue() : out);
    }
    return true;
  }

  /**
   * {@code address} as a web page's address.
   *
   * @throws IOException when it is not an {@code http} or {@code https} address with a host
   */
  static URI web(String address) throws IOException {
    try {
      var uri = new URI(address.strip());
      var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
      if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
        throw new IOException("not a web address: " + address);
      }
      return uri;
    } catch (URISyntaxException e) {
      throw new IOException("not a web address: " + address, e);
    }
  }

  /** The command that opens {@code uri} on {@code platform}. Pure. */
  static List<String> command(Platform platform, URI uri) {
    var text = uri.toASCIIString();
    return switch (platform) {
      case MAC -> List.of("open", text);
      case WINDOWS -> List.of("rundll32", "url.dll,FileProtocolHandler", text);
      default -> List.of("xdg-open", text);
    };
  }
}
