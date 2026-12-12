package lotus.studio.infrastructure.bots;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import lotus.studio.application.bots.AnswerCrew;
import lotus.studio.domain.Message;
import lotus.studio.domain.bots.BotsMessage;
import lotus.studio.domain.bots.CrewCall;
import org.junit.jupiter.api.Test;

/**
 * The crew's desk: each call reaches the inbox with a number of its own and waits for the answer to
 * that number; a call no one answers in time is told so, and a late answer finds no one.
 */
class CrewDeskTest {

  @Test
  void aCallWaitsForTheAnswerToItsNumber() throws Exception {
    var inbox = new LinkedBlockingQueue<Message>();
    var desk = new CrewDesk(inbox::add, Duration.ofSeconds(10), Duration.ofSeconds(10));
    var said = CompletableFuture.supplyAsync(() -> desk.spawn("s1", "reviewer", "Review", "Look"));
    var asked = (BotsMessage.Asked) inbox.poll(10, TimeUnit.SECONDS);

    assertThat(asked.session()).isEqualTo("s1");
    assertThat(asked.call()).isEqualTo(new CrewCall.Spawn("reviewer", "Review", "Look"));
    assertThat(desk.perform(new AnswerCrew(asked.id() + 1, "wrong"))).isEqualTo(false);
    assertThat(desk.perform(new AnswerCrew(asked.id(), "Started session s2."))).isEqualTo(true);
    assertThat(said.get(10, TimeUnit.SECONDS)).isEqualTo("Started session s2.");
    assertThat(desk.perform(new AnswerCrew(asked.id(), "again"))).isEqualTo(false);
  }

  @Test
  void aCallNoOneAnswersInTimeIsToldSoAndALateAnswerFindsNoOne() throws Exception {
    var inbox = new LinkedBlockingQueue<Message>();
    var desk = new CrewDesk(inbox::add, Duration.ofMillis(50), Duration.ofMillis(80));
    assertThat(desk.bots("s1")).isEqualTo("Lotus Studio did not answer in time.");
    assertThat(desk.saveBot("s1", Map.of("name", "x"))).startsWith("The user did not answer");
    var first = (BotsMessage.Asked) inbox.take();
    var second = (BotsMessage.Asked) inbox.take();
    assertThat(second.id()).isGreaterThan(first.id());
    assertThat(second.call().waitsOnUser()).isTrue();
    assertThat(desk.perform(new AnswerCrew(first.id(), "late"))).isEqualTo(false);
  }
}
