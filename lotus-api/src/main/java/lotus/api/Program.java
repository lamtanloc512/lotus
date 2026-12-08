package lotus.api;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A whole lotus-ui program: its initial state and work, a pure view and a pure update.
 *
 * <p>Two ways to build one:
 *
 * <ul>
 *   <li>{@link #of}: messages are app values ({@code sealed interface Msg}) handled by {@code
 *       update}.
 *   <li>{@link #simple}: each handler is an {@link Update}, an {@code S -> S} function applied as
 *       is.
 * </ul>
 *
 * <p>Value type: immutable; thread-safe if its state and functions are.
 *
 * @param init the initial state
 * @param initCmd the work to start with the initial state
 * @param view builds the tree for a state
 * @param update computes the next state and work for a message
 * @param faults the message, if any, that tells the program of a {@link Fault} the runtime survived
 *     (an error toast); never called for a fault in handling its own message
 * @param joins the one message that does what two messages in a row do, if there is one; the
 *     runtime applies it in their place, so a frame's run of streamed pieces is one step. Law:
 *     {@code update(update(s, a).state(), b)} has the state of {@code update(s, join(a, b))}, and
 *     the commands of both together
 * @param <S> the state type
 * @param <M> the message type
 */
public record Program<S, M>(
    S init,
    Cmd<M> initCmd,
    View<S, M> view,
    BiFunction<S, M, Next<S, M>> update,
    Function<Fault, Optional<M>> faults,
    BiFunction<M, M, Optional<M>> joins) {

  public Program {
    Objects.requireNonNull(init, "init");
    Objects.requireNonNull(initCmd, "initCmd");
    Objects.requireNonNull(view, "view");
    Objects.requireNonNull(update, "update");
    Objects.requireNonNull(faults, "faults");
    Objects.requireNonNull(joins, "joins");
  }

  /** A program that joins no messages. */
  public Program(
      S init,
      Cmd<M> initCmd,
      View<S, M> view,
      BiFunction<S, M, Next<S, M>> update,
      Function<Fault, Optional<M>> faults) {
    this(init, initCmd, view, update, faults, (a, b) -> Optional.empty());
  }

  /** A program that is not told of faults (the host still logs them) and joins no messages. */
  public Program(S init, Cmd<M> initCmd, View<S, M> view, BiFunction<S, M, Next<S, M>> update) {
    this(init, initCmd, view, update, fault -> Optional.empty());
  }

  /**
   * This program, told of each fault the runtime survives by the message {@code told} makes of it.
   */
  public Program<S, M> withFaults(Function<Fault, M> told) {
    Objects.requireNonNull(told, "told");
    return new Program<>(
        init, initCmd, view, update, fault -> Optional.of(told.apply(fault)), joins);
  }

  /**
   * This program, two messages in a row joined into one where {@code joins} gives one; see the law
   * on {@link #joins}.
   */
  public Program<S, M> withJoins(BiFunction<M, M, Optional<M>> joins) {
    return new Program<>(init, initCmd, view, update, faults, joins);
  }

  /** The message that tells this program of {@code fault}, if it wants one. */
  public Optional<M> told(Fault fault) {
    return Objects.requireNonNull(faults.apply(fault), "faults returned null");
  }

  /** The one message that does what {@code first} then {@code second} do, if there is one. */
  public Optional<M> joined(M first, M second) {
    return Objects.requireNonNull(joins.apply(first, second), "joins returned null");
  }

  /** A program whose messages are handled by {@code update}. */
  public static <S, M> Program<S, M> of(
      S init, View<S, M> view, BiFunction<S, M, Next<S, M>> update) {
    return new Program<>(init, Cmd.none(), view, update);
  }

  /** A program whose messages are handled by {@code update}, starting {@code initCmd}. */
  public static <S, M> Program<S, M> of(
      S init, Cmd<M> initCmd, View<S, M> view, BiFunction<S, M, Next<S, M>> update) {
    return new Program<>(init, initCmd, view, update);
  }

  /** A program whose handlers are {@code S -> S} functions. */
  public static <S> Program<S, Update<S>> simple(S init, View<S, Update<S>> view) {
    return new Program<>(init, Cmd.none(), view, (state, change) -> Next.of(change.apply(state)));
  }

  /** The next state and work after {@code message}. */
  public Next<S, M> step(S state, M message) {
    return Objects.requireNonNull(update.apply(state, message), "update returned null");
  }

  /** The tree for {@code state}. */
  public Node<M> render(S state) {
    return Objects.requireNonNull(view.render(state, Ui.of()), "view returned null");
  }
}
