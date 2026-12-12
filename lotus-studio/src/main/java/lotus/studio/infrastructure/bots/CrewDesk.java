package lotus.studio.infrastructure.bots;

import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import lotus.agent.Crew;
import lotus.studio.application.Performer;
import lotus.studio.application.bots.AnswerCrew;
import lotus.studio.domain.Message;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.CrewCall;

/**
 * The crew's tools as the window answers them (ADR 0076): each call an agent makes, from Studio's
 * own agent or from Claude Code and Codex through the crew's MCP server, is fired into the inbox as
 * a {@link BotsMessage.Asked} with a number of its own, and the caller waits until the loop answers
 * that number ({@link AnswerCrew}): two minutes for what the window answers by itself, half an hour
 * for a proposal the user saves or not. A call no one answers in time is told so and forgotten; a
 * late answer then finds no one and changes nothing.
 *
 * <p>Engine (OOP shell): thread-safe; agents call it from their own threads, the loop answers from
 * a command.
 */
@Singleton
public final class CrewDesk implements Crew, Performer<AnswerCrew> {

  /** How long a call waits for the window, and for the user. */
  static final Duration WAIT = Duration.ofMinutes(2), USER = Duration.ofMinutes(30);

  private final Consumer<Message> inbox;
  private final Duration wait;
  private final Duration user;
  private final AtomicLong calls = new AtomicLong();
  private final Map<Long, CompletableFuture<String>> waiting = new ConcurrentHashMap<>();

  @Inject
  public CrewDesk(Event<Message> events) {
    this(events::fire, WAIT, USER);
  }

  /** A desk that posts into {@code inbox} and waits {@code wait}, or {@code user} on the user. */
  CrewDesk(Consumer<Message> inbox, Duration wait, Duration user) {
    this.inbox = inbox;
    this.wait = wait;
    this.user = user;
  }

  @Override
  public String bots(String session) {
    return ask(session, new CrewCall.ListBots());
  }

  @Override
  public String spawn(String session, String bot, String title, String prompt) {
    return ask(session, new CrewCall.Spawn(text(bot), text(title), text(prompt)));
  }

  @Override
  public String status(String session, String child) {
    return ask(session, new CrewCall.Status(text(child)));
  }

  @Override
  public String message(String session, String child, String text) {
    return ask(session, new CrewCall.Tell(text(child), text(text)));
  }

  @Override
  public String saveBot(String session, Map<String, String> fields) {
    var kept = new HashMap<String, String>();
    fields.forEach((k, v) -> {
      if (k != null && v != null) {
        kept.put(k, v);
      }
    });
    return ask(session, new CrewCall.SaveBot(kept));
  }

  @Override
  public String deleteBot(String session, String id) {
    return ask(session, new CrewCall.DeleteBot(text(id)));
  }

  @Override
  public Class<AnswerCrew> performs() {
    return AnswerCrew.class;
  }

  /** Hands the answer to the call waiting for it; {@code false} when none waits any more. */
  @Override
  public Object perform(AnswerCrew request) {
    var waits = waiting.remove(request.call());
    return waits != null && waits.complete(request.text());
  }

  private String ask(String session, CrewCall call) {
    var id = calls.incrementAndGet();
    var answer = new CompletableFuture<String>();
    waiting.put(id, answer);
    try {
      inbox.accept(new BotsMessage.Asked(id, text(session), call));
      var limit = call.waitsOnUser() ? user : wait;
      return answer.get(limit.toMillis(), TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
      return call.waitsOnUser()
          ? "The user did not answer in time; propose it again later."
          : "Lotus Studio did not answer in time.";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "The call was stopped.";
    } catch (ExecutionException e) {
      return "Lotus Studio could not answer: " + e.getCause().getMessage();
    } finally {
      waiting.remove(id);
    }
  }

  private static String text(String s) {
    return s == null ? "" : s;
  }
}
