package lotus.studio.domain.commands;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lotus.api.Platform;

/**
 * Every command of a program, in order, and the pure functions that turn them and a {@link Keymap}
 * into key bindings and palette rows. Value type: no two commands share an id.
 *
 * <p>Laws:
 *
 * <ul>
 *   <li>Keys resolve: {@code keys(keymap, c, s)} holds exactly the bindings (of one stroke or of a
 *       sequence) in {@code c} of registered commands enabled in {@code s}, in key map order, each
 *       with {@code command.message(s)}.
 *   <li>Problems are found: an unknown id in the key map has a line in {@link #problems} naming it.
 *   <li>The palette is a subset: {@code palette(q)} holds registered commands only, each once.
 *   <li>The palette is stable: commands of one rank keep registry order, and a blank query gives
 *       every command in registry order.
 *   <li>The palette narrows: {@code palette(q + c)} is contained in {@code palette(q)}.
 * </ul>
 *
 * @param commands the commands, in order, with unique ids
 * @param <S> the program's state
 * @param <M> the program's message
 */
public record CommandRegistry<S, M>(List<Command<S, M>> commands) {

  /**
   * @throws IllegalArgumentException naming the id, if two commands share one
   */
  public CommandRegistry {
    commands = List.copyOf(commands);
    var seen = new HashSet<Command.Id>();
    for (var command : commands) {
      if (!seen.add(command.id())) {
        throw new IllegalArgumentException("two commands are named " + command.id().value());
      }
    }
  }

  /**
   * A key binding for a box: pressing {@code keystroke} sends {@code message}. Value type.
   *
   * @param keystroke one stroke or a sequence, in {@link Keymap.Keys} normal form, for {@code
   *     Box.onKey}
   * @param message what it sends
   * @param <M> the program's message
   */
  public record Key<M>(String keystroke, M message) {
    public Key {
      Objects.requireNonNull(keystroke, "keystroke");
      Objects.requireNonNull(message, "message");
    }
  }

  /**
   * A registry of {@code commands}, in order.
   *
   * @throws IllegalArgumentException naming the id, if two commands share one
   */
  public static <S, M> CommandRegistry<S, M> of(List<Command<S, M>> commands) {
    return new CommandRegistry<>(commands);
  }

  /**
   * A registry of {@code commands}, in order.
   *
   * @throws IllegalArgumentException naming the id, if two commands share one
   */
  @SafeVarargs
  public static <S, M> CommandRegistry<S, M> of(Command<S, M>... commands) {
    var list = new ArrayList<Command<S, M>>(commands.length);
    for (var command : commands) {
      list.add(command);
    }
    return new CommandRegistry<>(list);
  }

  /** The command named {@code id}, if registered. */
  @SuppressWarnings("unchecked") // the index was built from this registry's own commands
  public Optional<Command<S, M>> find(Command.Id id) {
    var index = INDEX.get();
    if (index == null || index.commands() != commands) {
      var byId = new HashMap<Command.Id, Command<?, ?>>(commands.size() * 2);
      for (var c : commands) {
        byId.put(c.id(), c);
      }
      index = new Index(commands, byId);
      INDEX.set(index);
    }
    return Optional.ofNullable((Command<S, M>) index.byId().get(id));
  }

  /** The commands of the registry asked last, by id. */
  private record Index(List<?> commands, Map<Command.Id, Command<?, ?>> byId) {}

  /**
   * The index of the registry {@link #find} was asked of last, so finding the commands of the key
   * map every frame costs a lookup each, not a walk of the registry.
   */
  private static final AtomicReference<Index> INDEX = new AtomicReference<>();

  /**
   * The key bindings to put on a box for {@code context} in {@code state}: each binding, of one
   * stroke or of a sequence, of a registered command enabled in {@code state}, in key map order,
   * with its message.
   */
  public List<Key<M>> keys(Keymap keymap, Keymap.Context context, S state) {
    var out = new ArrayList<Key<M>>();
    for (var b : bound(keymap, context)) {
      b.command().message(state).ifPresent(m -> out.add(new Key<>(b.keystroke(), m)));
    }
    return List.copyOf(out);
  }

  /**
   * A binding of {@code keymap} resolved to its registered command, before any state is asked.
   *
   * @param keystroke one stroke or a sequence, in {@link Keymap.Keys} normal form
   * @param command the command it runs
   * @param <S> the program's state
   * @param <M> the program's message
   */
  public record Bound<S, M>(String keystroke, Command<S, M> command) {
    public Bound {
      Objects.requireNonNull(keystroke, "keystroke");
      Objects.requireNonNull(command, "command");
    }
  }

  /**
   * The bindings in {@code context} of registered commands, in key map order: what {@link #keys}
   * asks the state about. It reads no state, so a view keeps it while the key map stays. Law:
   * {@code keys(k, c, s)} is {@code bound(k, c)} with each command's message in {@code s}, those
   * that cannot run left out.
   */
  public List<Bound<S, M>> bound(Keymap keymap, Keymap.Context context) {
    var byId = new HashMap<Command.Id, Command<S, M>>(commands.size() * 2);
    for (var c : commands) {
      byId.put(c.id(), c);
    }
    var out = new ArrayList<Bound<S, M>>();
    for (var b : keymap.bindings()) {
      if (b.context().equals(context)) {
        var c = byId.get(b.command());
        if (c != null) {
          out.add(new Bound<>(b.keys().toString(), c));
        }
      }
    }
    return List.copyOf(out);
  }

  /**
   * The commands whose {@code category + ": " + title} holds {@code query} (stripped, case ignored)
   * as a subsequence: titles that start with it first, then titles that contain it, then those
   * whose category and title together contain it, then the rest, each in registry order. A blank
   * query gives every command in registry order.
   */
  public List<Command<S, M>> palette(String query) {
    var q = query.strip().toLowerCase(Locale.ROOT);
    if (q.isEmpty()) {
      return commands;
    }
    return commands.stream()
        .filter(c -> subsequence((c.category() + ": " + c.title()).toLowerCase(Locale.ROOT), q))
        .sorted(Comparator.comparingInt(c -> rank(c, q)))
        .toList();
  }

  /**
   * One readable line per fault on {@code platform}: a binding of an unregistered command, and a
   * {@linkplain Keymap#conflicts conflict}.
   */
  public List<String> problems(Keymap keymap, Platform platform) {
    var out = new ArrayList<String>();
    for (var b : keymap.bindings()) {
      if (find(b.command()).isEmpty()) {
        out.add(
            b.context().name()
                + ": "
                + b.keys()
                + " binds "
                + b.command().value()
                + ", which is not a registered command");
      }
    }
    out.addAll(keymap.conflicts(platform));
    return List.copyOf(out);
  }

  private static int rank(Command<?, ?> command, String query) {
    int title = tier(command.title().toLowerCase(Locale.ROOT), query);
    if (title == 0 || title == 1) {
      return title;
    }
    int whole = tier((command.category() + " " + command.title()).toLowerCase(Locale.ROOT), query);
    return whole == 0 || whole == 1 ? 2 : title == 2 ? 3 : 4;
  }

  /** 0 when {@code name} starts with {@code q}, 1 when it holds it, 2 its letters in order, -1. */
  private static int tier(String name, String q) {
    return name.startsWith(q) ? 0 : name.contains(q) ? 1 : subsequence(name, q) ? 2 : -1;
  }

  private static boolean subsequence(String text, String query) {
    int at = 0;
    for (int i = 0; i < text.length() && at < query.length(); i++) {
      if (text.charAt(i) == query.charAt(at)) {
        at++;
      }
    }
    return at == query.length();
  }
}
