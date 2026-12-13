package lotus.studio.application;

import jakarta.enterprise.event.Observes;
import jakarta.inject.Singleton;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import lotus.api.Cmd;
import lotus.api.Program;
import lotus.api.Result;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;

/**
 * Where messages from outside come in: any bean fires a {@link Message} as a CDI event (a change on
 * disk, a server's report), the inbox queues it, and the program's loop takes it as if the user had
 * sent it. Nothing has to answer, so this is the one place events carry messages; requests that
 * answer go through the {@link Dispatcher}. A performer that fires at frame rate (a terminal's
 * screens) posts directly instead: the same queue, without a CDI dispatch on its parser thread.
 *
 * <p>Engine (OOP shell): thread-safe; observers fire from any thread.
 */
@Singleton
public final class Inbox {

  /** The inbox stopped being read (the window closed). Value type. */
  public record Closed(Result<Void> how) implements Message {}

  private final LinkedBlockingQueue<Message> queue = new LinkedBlockingQueue<>();

  /**
   * Queues {@code message} for the loop; called by the observer above and directly by performers.
   */
  public void post(@Observes Message message) {
    queue.add(message);
  }

  /** {@code program} that also reads the inbox from its start until it closes. */
  public Program<Studio, Message> attach(Program<Studio, Message> program) {
    return new Program<>(
        program.init(),
        program.initCmd().combine(listen()),
        program.view(),
        program.update(),
        program.faults(),
        program.joins());
  }

  /** What came in and was not read yet, taken out; for a headless host, which has no reader. */
  public List<Message> drain() {
    var out = new ArrayList<Message>();
    queue.drainTo(out);
    return out;
  }

  private Cmd<Message> listen() {
    return Cmd.stream(
        emit -> {
          while (true) {
            var message = queue.take();
            try {
              emit.accept(message);
            } catch (Throwable t) {
              // a failed wake must not end the stream: the message is queued in the loop already,
              // and the next one wakes it again; losing the stream would freeze every outside
              // message (terminal screens first) until the window next draws for another reason
              lotus.core.Report.line("inbox emit failed: " + t);
            }
          }
        },
        Closed::new);
  }
}
