package lotus.studio.domain.lsp;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every language Lotus Studio has a server for, as the disk and the search path were found at the
 * last look, in the order the Settings page lists them. Value type.
 *
 * @param entries by language id
 * @param autoInstall whether built-in servers are fetched when a file needs one
 */
public record ServerInventory(Map<String, Entry> entries, boolean autoInstall) {

  /** Nothing known yet. */
  public static final ServerInventory EMPTY = new ServerInventory(Map.of(), true);

  public ServerInventory {
    entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
  }

  /**
   * What is known of one language's server. Value type.
   *
   * @param onPath the program on the search path that serves it, if one is there
   * @param managed the version Lotus Studio has installed, if any
   * @param source where the user chose it to come from
   * @param can whether Lotus Studio can fetch and keep it
   * @param builtIn whether it is fetched by itself when a file needs it
   * @param server the server's name ({@code "Eclipse JDT Language Server"}, or its program)
   * @param about its licence and a note, or {@code ""}
   * @param install the line that installs it by hand on this platform, if there is one
   */
  public record Entry(
      Optional<Path> onPath,
      Optional<String> managed,
      ServerConfig.Source source,
      boolean can,
      boolean builtIn,
      String server,
      String about,
      Optional<String> install) {
    public Entry {
      Objects.requireNonNull(onPath, "onPath");
      Objects.requireNonNull(managed, "managed");
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(server, "server");
      Objects.requireNonNull(about, "about");
      Objects.requireNonNull(install, "install");
    }
  }
}
