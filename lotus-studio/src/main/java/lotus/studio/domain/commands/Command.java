package lotus.studio.domain.commands;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Something the user can do, named once and reached from keys and the palette: running it sends the
 * message {@code message} gives for the state, the feature's own. Value type.
 *
 * <p>Law: {@code enabled(s)} is {@code message(s).isPresent()}.
 *
 * @param id the command's unique name, such as {@code file.save}
 * @param title what the palette shows, such as {@code Save}
 * @param category the group the palette shows before the title, such as {@code File}
 * @param message the message for a state, empty when the command cannot run in it
 * @param <S> the program's state
 * @param <M> the program's message
 */
public record Command<S, M>(
    Command.Id id, String title, String category, Function<? super S, Optional<M>> message) {

  public Command {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(message, "message");
    if (Objects.requireNonNull(title, "title").isBlank()) {
      throw new IllegalArgumentException("command " + id.value() + " has a blank title");
    }
    if (Objects.requireNonNull(category, "category").isBlank()) {
      throw new IllegalArgumentException("command " + id.value() + " has a blank category");
    }
  }

  /**
   * A command's name: lower-case words joined by dots, at least two, such as {@code file.save} or
   * {@code view.theme-selector}. Value type.
   *
   * @param value the name
   */
  public record Id(String value) {

    private static final Pattern FORM = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z0-9][a-z0-9-]*)+");

    /**
     * @throws IllegalArgumentException if {@code value} is not lower-case words joined by dots
     */
    public Id {
      if (!FORM.matcher(Objects.requireNonNull(value, "value")).matches()) {
        throw new IllegalArgumentException(
            "command id \"" + value + "\" is not lower-case words joined by dots, like file.save");
      }
    }

    /** The id written {@code value}. */
    public static Id of(String value) {
      return new Id(value);
    }
  }

  /** A command that always sends {@code message}. */
  public static <S, M> Command<S, M> send(String id, String title, String category, M message) {
    Objects.requireNonNull(message, "message");
    return new Command<>(Id.of(id), title, category, s -> Optional.of(message));
  }

  /**
   * A command that sends what {@code message} gives for the state, and cannot run when it gives
   * nothing.
   */
  public static <S, M> Command<S, M> when(
      String id, String title, String category, Function<? super S, Optional<M>> message) {
    return new Command<>(Id.of(id), title, category, message);
  }

  /** The message running this command sends in {@code state}: empty when it cannot run. */
  public Optional<M> message(S state) {
    return Objects.requireNonNull(
        message.apply(state),
        () -> "command " + id.value() + " gave null instead of an empty message");
  }

  /** {@code true} if the command can run in {@code state}. */
  public boolean enabled(S state) {
    return message(state).isPresent();
  }
}
