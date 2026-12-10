package lotus.studio.domain.lsp;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the window knows of the servers Lotus Studio fetches itself: each one's {@link
 * Managed.Status}, what was found at the last look, and the notification that shows each fetch.
 * Value type.
 *
 * <p>Laws ({@code ServerRowsLawsTest}): one fetch per language at a time; a failure keeps the
 * usable version ({@link Managed#step}).
 *
 * @param status each managed language's state; a language not listed is {@link Managed.Missing}
 * @param inventory what was found on disk and the search path at the last look
 * @param toasts the notification showing each fetch's progress, by language
 */
public record Installs(
    Map<String, Managed.Status> status, ServerInventory inventory, Map<String, Integer> toasts) {

  /** Nothing known, nothing fetched. */
  public static final Installs NONE = new Installs(Map.of(), ServerInventory.EMPTY, Map.of());

  public Installs {
    status = Map.copyOf(status);
    Objects.requireNonNull(inventory, "inventory");
    toasts = Map.copyOf(toasts);
  }

  /** {@code language}'s state. */
  public Managed.Status of(String language) {
    return status.getOrDefault(language, new Managed.Missing());
  }

  /** With {@code language} in state {@code s}. */
  public Installs with(String language, Managed.Status s) {
    var map = new LinkedHashMap<>(status);
    map.put(language, s);
    return new Installs(map, inventory, toasts);
  }

  /** With {@code language}'s state after {@code e}. */
  public Installs step(String language, Managed.Event e) {
    return with(language, Managed.step(of(language), e));
  }

  /** With what the last look found. */
  public Installs inventory(ServerInventory i) {
    return new Installs(status, i, toasts);
  }

  /** With the notification {@code id} showing {@code language}'s fetch, or none. */
  public Installs toast(String language, Optional<Integer> id) {
    var map = new LinkedHashMap<>(toasts);
    id.ifPresentOrElse(i -> map.put(language, i), () -> map.remove(language));
    return new Installs(status, inventory, map);
  }
}
