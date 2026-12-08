package lotus.agent.secrets;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Secrets in a map, gone with the process: the fake tests use. Thread-safe. */
final class MemorySecrets implements Secrets {

  private final Map<String, String> values = new ConcurrentHashMap<>();
  private final String where;

  MemorySecrets(String where) {
    this.where = Objects.requireNonNull(where, "where");
  }

  private static String key(String service, String account) {
    return Objects.requireNonNull(service, "service")
        + "\u0000"
        + Objects.requireNonNull(account, "account");
  }

  @Override
  public void put(String service, String account, String value) {
    values.put(key(service, account), Objects.requireNonNull(value, "value"));
  }

  @Override
  public Optional<String> get(String service, String account) {
    return Optional.ofNullable(values.get(key(service, account)));
  }

  @Override
  public void delete(String service, String account) {
    values.remove(key(service, account));
  }

  @Override
  public String where() {
    return where;
  }
}
