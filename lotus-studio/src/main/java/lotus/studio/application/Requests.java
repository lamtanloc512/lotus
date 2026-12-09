package lotus.studio.application;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.function.Function;
import lotus.api.Cmd;
import lotus.api.Result;
import lotus.studio.domain.Message;

/** How a handler asks for I/O, or for another feature to act: as commands it returns. */
public final class Requests {

  private Requests() {}

  /**
   * The work of a command that asks for {@code request}: run before {@link Dispatcher#bind} gives
   * it to its performer, it fails. Value type.
   */
  public record Ask<T>(Request<T> request) implements Callable<T> {
    public Ask {
      Objects.requireNonNull(request, "request");
    }

    @Override
    public T call() {
      throw new IllegalStateException("a request never bound to a performer: " + request);
    }
  }

  /** A command asking for {@code request}, answering with {@code onResult} of what it gave. */
  public static <T> Cmd<Message> ask(
      Request<T> request, Function<? super Result<T>, ? extends Message> onResult) {
    return Cmd.perform(new Ask<>(request), onResult);
  }

  /** A command that sends {@code message} next, for whichever feature answers it. */
  public static Cmd<Message> send(Message message) {
    return Cmd.after(Duration.ZERO, message);
  }
}
