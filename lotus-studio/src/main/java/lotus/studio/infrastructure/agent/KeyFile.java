package lotus.studio.infrastructure.agent;

import java.io.IOException;
import java.io.Reader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import lotus.agent.AtomicFile;
import lotus.agent.scope.AgentSettings;

/**
 * The API keys Lotus Studio keeps: {@code agent.properties} in its folder, one {@code
 * <provider>.api_key} line each, readable and writable by the user only and written whole, so a
 * crash never leaves half of it. A key in the environment ({@code ANTHROPIC_API_KEY}, {@code
 * OPENAI_API_KEY}) wins over the file. Engine: blocking I/O, off the UI thread.
 */
public final class KeyFile {

  private final Path file;

  /** The keys in {@code agent.properties} under {@code home}. */
  public KeyFile(Path home) {
    this.file = home.resolve("agent.properties");
  }

  /** The name of the variable that gives {@code p}'s key, if a key serves it. */
  static Optional<String> variable(AgentSettings.Provider p) {
    return switch (p) {
      case ANTHROPIC -> Optional.of("ANTHROPIC_API_KEY");
      case OPENAI -> Optional.of("OPENAI_API_KEY");
      case CLAUDE_CODE, CODEX, OPENCODE -> Optional.empty();
    };
  }

  /** {@code p}'s key: the environment's, else the file's; {@code ""} when it has none. */
  public String key(AgentSettings.Provider p) {
    var name = variable(p);
    if (name.isEmpty()) {
      return "";
    }
    var given = System.getenv(name.get());
    if (given != null && !given.isBlank()) {
      return given.strip();
    }
    try {
      return read().getProperty(property(p), "").strip();
    } catch (IOException e) {
      return "";
    }
  }

  /** Whether {@code p}'s key comes from the environment, which the file cannot change. */
  public boolean fromEnvironment(AgentSettings.Provider p) {
    return variable(p).map(System::getenv).filter(v -> !v.isBlank()).isPresent();
  }

  /** Keeps {@code key} as {@code p}'s, or forgets it for {@code ""}; the other keys stay. */
  public synchronized void keep(AgentSettings.Provider p, String key) throws IOException {
    if (variable(p).isEmpty()) {
      throw new IOException("This provider signs in by itself and takes no key here");
    }
    var props = read();
    if (key.isBlank()) {
      props.remove(property(p));
    } else {
      props.setProperty(property(p), key.strip());
    }
    var out = new StringWriter();
    props.store(out, "Lotus Studio's API keys");
    AtomicFile.writePrivateString(file, out.toString());
  }

  private Properties read() throws IOException {
    var props = new Properties();
    if (Files.isReadable(file)) {
      try (Reader in = Files.newBufferedReader(file)) {
        props.load(in);
      }
    }
    return props;
  }

  private static String property(AgentSettings.Provider p) {
    return p.name().toLowerCase(Locale.ROOT) + ".api_key";
  }
}
