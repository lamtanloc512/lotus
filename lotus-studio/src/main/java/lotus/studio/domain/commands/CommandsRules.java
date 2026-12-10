package lotus.studio.domain.commands;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * The palette's and the key map's pure rules.
 *
 * <p>Laws ({@code PaletteLawsTest}): the listed commands are exactly the registry's commands
 * enabled in the state, without the palette itself, each once; typed text never adds a command;
 * with an empty field the commands run before come first, most recent first, at most {@link
 * Commands#RECENT}, then the rest in registry order; moving keeps the chosen row in the list.
 */
public final class CommandsRules {

  private CommandsRules() {}

  /**
   * The commands the palette lists for {@code typed}: the commands of {@code registry} that give a
   * message in {@code state}, except the palette itself. Empty text lists first the {@code recent}
   * ones that still run (in that order, at most {@link Commands#RECENT}), then the rest in registry
   * order; other text keeps what {@link CommandRegistry#palette} ranks for it.
   */
  public static <S, M> List<Command<S, M>> listed(
      CommandRegistry<S, M> registry, S state, List<Command.Id> recent, String typed) {
    if (!typed.isBlank()) {
      return registry.palette(typed).stream().filter(c -> runs(c, state)).toList();
    }
    var all = registry.commands().stream().filter(c -> runs(c, state)).toList();
    var first = new ArrayList<Command<S, M>>();
    for (var id : recent) {
      all.stream()
          .filter(c -> c.id().equals(id))
          .findFirst()
          .filter(c -> !first.contains(c))
          .ifPresent(first::add);
    }
    var head = first.stream().limit(Commands.RECENT).toList();
    var out = new ArrayList<>(head);
    all.stream().filter(c -> !head.contains(c)).forEach(out::add);
    return List.copyOf(out);
  }

  private static <S, M> boolean runs(Command<S, M> command, S state) {
    return !command.id().equals(StudioCommands.PALETTE) && command.enabled(state);
  }

  /**
   * The rows the palette shows in {@code s}; none while it is closed. The commands run lately come
   * first only with {@code command_palette.use_command_history} on.
   */
  public static List<Command<Studio, Message>> rows(Studio s) {
    var c = s.commands();
    var recent =
        s.inUse().options().bool("command_palette.use_command_history")
            ? c.recent()
            : List.<Command.Id>of();
    return c.palette()
        .map(p -> listed(StudioCommands.REGISTRY, s, recent, p.typed()))
        .orElse(List.of());
  }

  /** {@code s} with the palette open on an empty field; the same state when it is open. */
  public static Studio show(Studio s) {
    return s.commands().palette().isPresent()
        ? s
        : with(s, s.commands().palette(Optional.of(Palette.EMPTY)));
  }

  /** The field holds {@code raw} (line breaks dropped), the first row chosen. */
  public static Studio typed(Studio s, String raw) {
    var text = raw.replace("\n", "").replace("\r", "");
    return s.commands()
        .palette()
        .filter(p -> !p.typed().equals(text))
        .map(p -> with(s, s.commands().palette(Optional.of(new Palette(text, 0)))))
        .orElse(s);
  }

  /** The chosen row moved by {@code delta}, wrapping round; nothing when no row is listed. */
  public static Studio move(Studio s, int delta) {
    var open = s.commands().palette();
    int n = rows(s).size();
    if (open.isEmpty() || n == 0) {
      return s;
    }
    var p = open.get();
    return with(
        s,
        s.commands()
            .palette(Optional.of(new Palette(p.typed(), Math.floorMod(p.selected() + delta, n)))));
  }

  /** The chosen row's command, while the palette is open and lists it. */
  public static Optional<Command.Id> chosen(Studio s) {
    var rows = rows(s);
    return s.commands()
        .palette()
        .filter(p -> p.selected() < rows.size())
        .map(p -> rows.get(p.selected()).id());
  }

  /**
   * Running {@code id} from the palette: the palette closed with {@code id} the most recent, and
   * the message the command sends there; empty when the palette is closed or the command cannot
   * run.
   */
  public static Optional<Ran> run(Studio s, Command.Id id) {
    if (s.commands().palette().isEmpty()) {
      return Optional.empty();
    }
    var closed = with(s, s.commands().ran(id));
    return StudioCommands.REGISTRY
        .find(id)
        .flatMap(c -> c.message(closed))
        .map(m -> new Ran(closed, m));
  }

  /**
   * The state after running a command, and the message it sends. Value type.
   *
   * @param state the state, the palette closed
   * @param message the command's message
   */
  public record Ran(Studio state, Message message) {}

  /** {@code s} with the palette closed. */
  public static Studio close(Studio s) {
    return with(s, s.commands().palette(Optional.empty()));
  }

  /**
   * {@code s} with the user's keys read from {@code text} in {@code file}, and a notice naming
   * their problems when they have any.
   */
  public static Studio keys(Studio s, Path file, String text) {
    var read = UserKeys.read(Optional.of(file), text, s.commands().platform());
    var next = with(s, s.commands().user(read));
    return read.problems().isEmpty()
        ? next
        : next.notice("Key map: " + String.join("; ", read.problems()));
  }

  /** Whether {@code file} is the user's key map file. */
  public static boolean isKeymap(Studio s, Path file) {
    return s.commands()
        .user()
        .file()
        .filter(f -> f.normalize().equals(file.normalize()))
        .isPresent();
  }

  private static Studio with(Studio s, Commands c) {
    return s.commands(c);
  }
}
