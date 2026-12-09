package lotus.agent.secrets;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;

/**
 * Where Lotuspad keeps a secret the user gave it (an MCP server's token), by {@code (service,
 * account)}: the system's own keyring where one answers, else a file only the user can read. A
 * port: {@link #platform} picks the store of this machine, {@link #memory} is the fake tests use.
 * Implementations are thread-safe; calls may block (a keyring may ask the user to unlock it), so
 * call them off the UI thread.
 *
 * <p>Laws ({@code SecretsLawsTest}, held by every store): {@code get} after {@code put} gives the
 * value put; a second {@code put} replaces the first; {@code get} after {@code delete} is empty;
 * deleting what is not there does nothing; one {@code (service, account)} never reads another's.
 */
public interface Secrets {

  /**
   * Keeps {@code value} for {@code (service, account)}, in place of any value kept before.
   *
   * @throws IOException when the store refuses it (too long, locked, no store at all)
   */
  void put(String service, String account, String value) throws IOException;

  /**
   * The value kept for {@code (service, account)}, if any.
   *
   * @throws IOException when the store cannot be read
   */
  Optional<String> get(String service, String account) throws IOException;

  /**
   * Forgets the value kept for {@code (service, account)}; nothing when there is none.
   *
   * @throws IOException when the store cannot be changed
   */
  void delete(String service, String account) throws IOException;

  /**
   * Where the values are kept, as the user reads it: {@code macOS Keychain}, {@code Windows
   * Credential Manager}, {@code Secret Service}, {@code a file only you can read}.
   */
  String where();

  /** What the fallback says it is. */
  String FILE = "a file only you can read";

  /**
   * The store of this machine: the macOS Keychain, the Windows Credential Manager, the Secret
   * Service on Linux (through libsecret, else {@code secret-tool}), else {@code secrets.json} in
   * {@code settings} with mode 600. Which one is decided at its first use, never before, so making
   * it costs nothing and asks nothing.
   */
  static Secrets platform(Path settings) {
    return new Platform(settings);
  }

  /** A store in memory, empty, for tests: it never reaches the system. */
  static Secrets memory() {
    return new MemorySecrets("memory");
  }

  /** A store that keeps nothing: {@code get} is empty, {@code put} refuses. */
  static Secrets none() {
    return None.INSTANCE;
  }

  /** The store {@code platform} picks, made at the first call. */
  final class Platform implements Secrets {
    private final Path settings;
    private volatile Secrets chosen;

    private Platform(Path settings) {
      this.settings = settings;
    }

    private Secrets chosen() {
      var c = chosen;
      if (c == null) {
        synchronized (this) {
          c = chosen;
          if (c == null) {
            c = pick(settings);
            chosen = c;
          }
        }
      }
      return c;
    }

    private static Secrets pick(Path settings) {
      var file = new FileSecrets(settings.resolve(FileSecrets.NAME));
      var os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
      try {
        if (os.contains("mac")) {
          return Keychain.load().<Secrets>map(k -> k).orElse(file);
        }
        if (os.contains("win")) {
          return CredentialManager.load().<Secrets>map(c -> c).orElse(file);
        }
        var lib = LibSecret.load();
        if (lib.isPresent()) {
          return lib.get();
        }
        return SecretTool.load().<Secrets>map(s -> s).orElse(file);
      } catch (RuntimeException | LinkageError e) {
        System.err.println("lotuspad: no keyring, secrets go in " + file.file() + ": " + e);
        return file;
      }
    }

    @Override
    public void put(String service, String account, String value) throws IOException {
      chosen().put(service, account, value);
    }

    @Override
    public Optional<String> get(String service, String account) throws IOException {
      var found = chosen().get(service, account);
      // The store this launch picked depends on how the app was started (a packaged app reaches
      // the system keyring, a plain terminal launch may not), so a secret kept in the file by
      // one launch style must still be found by the other: the file is read when the chosen
      // store has nothing.
      return found.isPresent()
          ? found
          : new FileSecrets(settings.resolve(FileSecrets.NAME)).get(service, account);
    }

    @Override
    public void delete(String service, String account) throws IOException {
      chosen().delete(service, account);
      new FileSecrets(settings.resolve(FileSecrets.NAME)).delete(service, account);
    }

    @Override
    public String where() {
      return chosen().where();
    }
  }

  /** The store that keeps nothing. */
  enum None implements Secrets {
    INSTANCE;

    @Override
    public void put(String service, String account, String value) throws IOException {
      throw new IOException("Secrets are not kept here");
    }

    @Override
    public Optional<String> get(String service, String account) {
      return Optional.empty();
    }

    @Override
    public void delete(String service, String account) {}

    @Override
    public String where() {
      return "nowhere";
    }
  }
}
