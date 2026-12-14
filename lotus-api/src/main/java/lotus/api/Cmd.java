package lotus.api;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A description of work for the runtime to do. A {@code Cmd} never runs anything itself: the
 * runtime executes it off the UI thread and turns the outcome into a message.
 *
 * <p>Monoid: {@link #none()} with {@link #combine}. Combining flattens to the list of leaf
 * commands, so
 *
 * <ul>
 *   <li>Associativity: {@code a.combine(b).combine(c).equals(a.combine(b.combine(c)))}
 *   <li>Identity: {@code none().combine(a).equals(a) && a.combine(none()).equals(a)}
 * </ul>
 *
 * <p>Value type: immutable; thread-safe if its functions are.
 *
 * @param <M> the message type the outcome becomes
 */
public sealed interface Cmd<M> permits Cmd.None, Cmd.Batch, Cmd.Leaf {

  /** One piece of work: {@link Perform} (one outcome) or {@link Stream} (messages as they come). */
  sealed interface Leaf<M> extends Cmd<M> permits Perform, Stream, After, Announce, Copy {}

  /**
   * Work that reports as it goes: {@code work} runs off the UI thread and may {@code emit} any
   * number of messages while it runs (each reaches {@code update} in order, as soon as the runtime
   * can); when it returns or throws, {@code done} of its outcome is sent last. For an agent's or a
   * download's progress, a log being followed, a server's events.
   *
   * @param work the work, given the function that sends a message
   * @param done turns the end (or the exception's message) into a last message
   * @param <M> the message type
   */
  record Stream<M>(Work<M> work, Function<? super Result<Void>, ? extends M> done)
      implements Leaf<M> {
    public Stream {
      Objects.requireNonNull(work, "work");
      Objects.requireNonNull(done, "done");
    }
  }

  /**
   * Streaming work: may call {@code emit} from its own thread as often as it likes.
   *
   * @param <M> the message type
   */
  @FunctionalInterface
  interface Work<M> {
    /** Runs, sending messages through {@code emit}. */
    void run(Consumer<? super M> emit) throws Exception;
  }

  /**
   * Runs {@code work} off the UI thread, sending what it emits and then {@code done} of its end.
   */
  static <M> Cmd<M> stream(Work<M> work, Function<? super Result<Void>, ? extends M> done) {
    return new Stream<>(work, done);
  }

  /**
   * No work.
   *
   * @param <M> the message type
   */
  record None<M>() implements Cmd<M> {}

  /**
   * Several leaf commands, run independently. Always holds two or more leaves.
   *
   * @param commands the leaves, in order
   * @param <M> the message type
   */
  record Batch<M>(List<Leaf<M>> commands) implements Cmd<M> {
    /**
     * @throws IllegalArgumentException if fewer than two commands
     */
    public Batch {
      commands = List.copyOf(commands);
      if (commands.size() < 2) {
        throw new IllegalArgumentException(
            "a batch needs two or more commands, got " + commands.size());
      }
    }
  }

  /**
   * Runs {@code work} off the UI thread and sends {@code toMessage} of its outcome. A thrown
   * exception becomes an {@link Result.Err} carrying its message.
   *
   * @param work the blocking work
   * @param toMessage turns the outcome into a message
   * @param <T> the work's result type
   * @param <M> the message type
   */
  record Perform<T, M>(
      Callable<? extends T> work, Function<? super Result<T>, ? extends M> toMessage)
      implements Leaf<M> {
    public Perform {
      Objects.requireNonNull(work, "work");
      Objects.requireNonNull(toMessage, "toMessage");
    }
  }

  /**
   * Sends {@code message} after {@code delay}: a notification that hides itself, a debounce. The
   * runtime keeps the time, so a headless host's virtual clock decides when it comes.
   *
   * @param delay how long to wait, not negative
   * @param message what to send then
   * @param <M> the message type
   */
  record After<M>(Duration delay, M message) implements Leaf<M> {
    public After {
      Objects.requireNonNull(delay, "delay");
      Objects.requireNonNull(message, "message");
      if (delay.isNegative()) {
        throw new IllegalArgumentException("a delay is never negative, got " + delay);
      }
    }
  }

  /**
   * Puts {@code text} on the system clipboard as plain text, as the user's own Copy would: the
   * runtime sets it on the UI thread when the command starts (ADR 0141). Sends no message.
   *
   * @param text what to copy
   * @param <M> the message type
   */
  record Copy<M>(String text) implements Leaf<M> {
    public Copy {
      Objects.requireNonNull(text, "text");
    }
  }

  /**
   * Has screen readers say {@code text} without moving the focus: a notification, the end of a long
   * task. The runtime keeps the last thing said on a live region of the window, read {@code how}
   * soon; saying the same text again is read again. Sends no message.
   *
   * @param text what to say, not blank
   * @param how how soon a reader says it
   * @param <M> the message type
   */
  record Announce<M>(String text, Access.Politeness how) implements Leaf<M> {
    public Announce {
      Objects.requireNonNull(text, "text");
      Objects.requireNonNull(how, "how");
      if (text.isBlank()) {
        throw new IllegalArgumentException("an announcement says something");
      }
    }
  }

  /**
   * Has screen readers say {@code text} when they finish what they are saying; see {@link
   * Announce}.
   */
  static <M> Cmd<M> announce(String text) {
    return new Announce<>(text, Access.Politeness.POLITE);
  }

  /** Has screen readers say {@code text}, {@code how} soon; see {@link Announce}. */
  static <M> Cmd<M> announce(String text, Access.Politeness how) {
    return new Announce<>(text, how);
  }

  /** Puts {@code text} on the system clipboard; see {@link Copy}. */
  static <M> Cmd<M> copy(String text) {
    return new Copy<>(text);
  }

  /** Sends {@code message} after {@code delay}; see {@link After}. */
  static <M> Cmd<M> after(Duration delay, M message) {
    return new After<>(delay, message);
  }

  /** No work; the identity of {@link #combine}. */
  static <M> Cmd<M> none() {
    return new None<>();
  }

  /** Runs {@code work} off the UI thread and sends {@code toMessage} of its outcome. */
  static <T, M> Cmd<M> perform(
      Callable<? extends T> work, Function<? super Result<T>, ? extends M> toMessage) {
    return new Perform<>(work, toMessage);
  }

  /** All of {@code commands}, flattened. */
  @SafeVarargs
  static <M> Cmd<M> batch(Cmd<M>... commands) {
    Cmd<M> out = none();
    for (var c : commands) {
      out = out.combine(c);
    }
    return out;
  }

  /** This command's leaves followed by {@code other}'s. */
  default Cmd<M> combine(Cmd<M> other) {
    Objects.requireNonNull(other, "other");
    var leaves = new ArrayList<Leaf<M>>(leaves());
    leaves.addAll(other.leaves());
    return switch (leaves.size()) {
      case 0 -> none();
      case 1 -> leaves.getFirst();
      default -> new Batch<>(leaves);
    };
  }

  /** The leaf commands, in order. */
  default List<Leaf<M>> leaves() {
    return switch (this) {
      case None<M> _ -> List.of();
      case Batch<M>(var commands) -> commands;
      case Leaf<M> leaf -> List.of(leaf);
    };
  }
}
