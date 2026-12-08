package lotus.agent.secrets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import lotus.agent.AtomicFile;
import lotus.agent.Json;

/**
 * Secrets in a JSON file readable and writable by its owner only (mode 600), for a machine with no
 * keyring that answers (a headless Linux, WSL, a container). Not encrypted: it is as safe as the
 * user's account, and says so ({@link Secrets#FILE}). A file whose mode lets others read it is made
 * owner-only again at the next write. Thread-safe within a process.
 *
 * <p>The file: {@code {"version": 1, "secrets": {"service": {"account": "value"}}}}.
 */
final class FileSecrets implements Secrets {

  /** The file's name in the settings folder. */
  static final String NAME = "secrets.json";

  private static final Set<PosixFilePermission> OTHERS =
      Set.of(
          PosixFilePermission.GROUP_READ,
          PosixFilePermission.GROUP_WRITE,
          PosixFilePermission.OTHERS_READ,
          PosixFilePermission.OTHERS_WRITE);

  private final Path file;

  FileSecrets(Path file) {
    this.file = Objects.requireNonNull(file, "file");
  }

  Path file() {
    return file;
  }

  private Map<String, Map<String, String>> read() throws IOException {
    var out = new TreeMap<String, Map<String, String>>();
    if (!Files.isRegularFile(file)) {
      return out;
    }
    var root =
        Json.object(Files.readString(file))
            .orElseThrow(() -> new IOException(file + " is not a JSON object; fix it first"));
    if (root.get("secrets").orElse(null) instanceof Json.Obj services) {
      services
          .fields()
          .forEach((service, accounts) -> {
            if (accounts instanceof Json.Obj a) {
              var values = new TreeMap<String, String>();
              a.fields()
                  .forEach((account, v) -> {
                    if (v instanceof Json.Str(var s)) {
                      values.put(account, s);
                    }
                  });
              out.put(service, values);
            }
          });
    }
    return out;
  }

  private void write(Map<String, Map<String, String>> all) throws IOException {
    var services = new LinkedHashMap<String, Json>();
    all.forEach((service, accounts) -> {
      if (!accounts.isEmpty()) {
        var a = new LinkedHashMap<String, Json>();
        accounts.forEach((k, v) -> a.put(k, new Json.Str(v)));
        services.put(service, new Json.Obj(a));
      }
    });
    var root = new LinkedHashMap<String, Json>();
    root.put("version", new Json.Num("1"));
    root.put("secrets", new Json.Obj(services));
    AtomicFile.privateFolders(file.toAbsolutePath().getParent());
    AtomicFile.writePrivateString(file, new Json.Obj(root).render() + "\n");
  }

  /** Whether others than the owner may read or write the file now. */
  boolean open() throws IOException {
    if (!Files.isRegularFile(file)
        || !file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
      return false;
    }
    var mode = Files.getPosixFilePermissions(file);
    return mode.stream().anyMatch(OTHERS::contains);
  }

  @Override
  public synchronized void put(String service, String account, String value) throws IOException {
    Objects.requireNonNull(value, "value");
    var all = read();
    all.computeIfAbsent(service, s -> new TreeMap<>()).put(account, value);
    write(all);
  }

  @Override
  public synchronized Optional<String> get(String service, String account) throws IOException {
    return Optional.ofNullable(read().getOrDefault(service, Map.of()).get(account));
  }

  @Override
  public synchronized void delete(String service, String account) throws IOException {
    var all = read();
    var accounts = all.get(service);
    if (accounts == null || accounts.remove(account) == null) {
      if (open()) {
        write(all);
      }
      return;
    }
    write(all);
  }

  @Override
  public String where() {
    return FILE;
  }
}
