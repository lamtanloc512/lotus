package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ModelHttpException;
import io.agentscope.core.model.ToolSchema;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import lotus.agent.AgentEvent;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

/**
 * A model that tries again: what it retries, how often, what it says, and what it never repeats.
 */
class ResilientTest {

  /** A service answer with an HTTP status, as the model libraries raise them. */
  static final class Http extends RuntimeException implements ModelHttpException {
    private static final long serialVersionUID = 1L;
    private final int status;

    Http(int status, String message) {
      super(message);
      this.status = status;
    }

    @Override
    public Integer getStatusCode() {
      return status;
    }
  }

  private static final Resilient.Backoff QUICK =
      new Resilient.Backoff(3, Duration.ofMillis(20), Duration.ofMillis(60));

  private static ChatResponse text(String t) {
    return new ChatResponse("r", List.of(TextBlock.builder().text(t).build()), null, null, null);
  }

  /** An inner model whose n-th call is {@code script.get(n)}, counting the calls. */
  private static Model scripted(AtomicInteger calls, List<Supplier<Flux<ChatResponse>>> script) {
    return new Model() {
      @Override
      public Flux<ChatResponse> stream(
          List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(
            () -> script.get(Math.min(calls.getAndIncrement(), script.size() - 1)).get());
      }

      @Override
      public String getModelName() {
        return "scripted";
      }
    };
  }

  private static List<ChatResponse> run(Model m) {
    return m.stream(List.of(), List.of(), GenerateOptions.builder().build())
        .collectList()
        .block(Duration.ofSeconds(10));
  }

  @Test
  void aRateLimitedCallIsTriedAgainAndSaysSo() {
    var calls = new AtomicInteger();
    var said = new CopyOnWriteArrayList<AgentEvent>();
    var m =
        new Resilient(
            scripted(
                calls,
                List.of(
                    () -> Flux.error(new Http(429, "slow down")),
                    () -> Flux.error(new Http(429, "slow down")),
                    () -> Flux.just(text("ok")))),
            said::add,
            QUICK,
            Duration.ofSeconds(5));
    assertThat(run(m)).hasSize(1);
    assertThat(calls).hasValue(3);
    assertThat(said)
        .containsExactly(
            new AgentEvent.Status("Rate limited, retrying in 1 s"),
            new AgentEvent.Status("Rate limited, retrying in 1 s"),
            new AgentEvent.Status(""));
  }

  @Test
  void theRetriesAreBoundedAndTheErrorSaysWhatHappened() {
    var calls = new AtomicInteger();
    var said = new ArrayList<AgentEvent>();
    var m =
        new Resilient(
            scripted(calls, List.of(() -> Flux.error(new Http(529, "Overloaded")))),
            said::add,
            QUICK,
            Duration.ofSeconds(5));
    assertThatThrownBy(() -> run(m))
        .hasMessageContaining("The model is overloaded (tried 4 times)")
        .hasMessageContaining("Overloaded");
    assertThat(calls).hasValue(4); // one try and three retries, no layer under repeats them
    assertThat(said.getLast()).isEqualTo(new AgentEvent.Status(""));
  }

  @Test
  void aRefusalIsNotRetried() {
    var calls = new AtomicInteger();
    var said = new ArrayList<AgentEvent>();
    var m =
        new Resilient(
            scripted(calls, List.of(() -> Flux.error(new Http(401, "bad key")))),
            said::add,
            QUICK,
            Duration.ofSeconds(5));
    assertThatThrownBy(() -> run(m)).isInstanceOf(Http.class).hasMessage("bad key");
    assertThat(calls).hasValue(1);
    assertThat(said).isEmpty();
  }

  @Test
  void aCallThatAlreadyShowedContentIsNeverRepeated() {
    var calls = new AtomicInteger();
    var m =
        new Resilient(
            scripted(
                calls,
                List.of(() ->
                    Flux.concat(
                        Flux.just(text("half")), Flux.error(new IOException("connection reset"))))),
            e -> {},
            QUICK,
            Duration.ofSeconds(5));
    assertThatThrownBy(() -> run(m)).hasMessageContaining("connection reset");
    assertThat(calls).hasValue(1);
  }

  @Test
  void aDroppedConnectionBeforeAnyContentIsRetried() {
    var calls = new AtomicInteger();
    var said = new ArrayList<AgentEvent>();
    var m =
        new Resilient(
            scripted(
                calls,
                List.of(
                    () -> Flux.error(new IOException("connection reset")),
                    () -> Flux.just(text("ok")))),
            said::add,
            QUICK,
            Duration.ofSeconds(5));
    assertThat(run(m)).hasSize(1);
    assertThat(said).first().isEqualTo(new AgentEvent.Status("Network problem, retrying in 1 s"));
  }

  @Test
  void aStreamThatSendsNothingCountsAsFailedAndEndsWithWords() {
    var calls = new AtomicInteger();
    var said = new ArrayList<AgentEvent>();
    var m =
        new Resilient(
            scripted(calls, List.of(() -> Flux.never())),
            said::add,
            new Resilient.Backoff(1, Duration.ofMillis(10), Duration.ofMillis(10)),
            Duration.ofMillis(100));
    assertThatThrownBy(() -> run(m))
        .hasMessageContaining("The model stopped answering (tried 2 times)");
    assertThat(calls).hasValue(2);
  }

  @Test
  void aStreamThatGoesSilentAfterContentEndsWithoutRepeatingIt() {
    var calls = new AtomicInteger();
    var m =
        new Resilient(
            scripted(calls, List.of(() -> Flux.concat(Flux.just(text("half")), Flux.never()))),
            e -> {},
            QUICK,
            Duration.ofMillis(100));
    assertThatThrownBy(() -> run(m)).hasMessageContaining("The model sent nothing for");
    assertThat(calls).hasValue(1);
  }
}
