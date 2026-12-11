package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import org.junit.jupiter.api.Test;

/**
 * How the agent port sums a conversation up ({@link AgentPort#summarize}): the model's text, asked
 * in a session of its own, which is forgotten after; a call the model wants stops the run; nothing
 * written is a failure that says why.
 */
class SummarizeTest {

  /** A port whose run reports {@code events}, keeping what it was asked to stop and forget. */
  private static final class Scripted implements AgentPort {
    final List<AgentEvent> events;
    final List<String> stopped = new ArrayList<>();
    final List<String> forgotten = new ArrayList<>();
    Session.Mode mode;

    Scripted(List<AgentEvent> events) {
      this.events = events;
    }

    @Override
    public boolean ready() {
      return true;
    }

    @Override
    public void run(
        Path root, Session session, String request, Session.Mode m, Consumer<AgentEvent> emit) {
      mode = m;
      events.forEach(emit);
    }

    @Override
    public void answer(
        Path root,
        String session,
        Map<String, Boolean> allowed,
        Session.Mode m,
        Consumer<AgentEvent> emit) {}

    @Override
    public void stop(String session) {
      stopped.add(session);
    }

    @Override
    public void forget(Path root, String session) {
      forgotten.add(session);
    }
  }

  @Test
  void theModelsTextIsTheSummaryAndItsSessionIsForgotten() throws IOException {
    var port =
        new Scripted(
            List.of(
                new AgentEvent.Text("b1", " The gist"),
                new AgentEvent.Text("b1", ", in short. "),
                new AgentEvent.Finished("", false)));
    assertThat(port.summarize(Path.of("/p"), "sum it up")).isEqualTo("The gist, in short.");
    assertThat(port.mode).isEqualTo(Session.Mode.PLAN);
    assertThat(port.forgotten).singleElement().asString().startsWith("summary-");
  }

  @Test
  void aCallTheModelWantsStopsTheRun() throws IOException {
    var port =
        new Scripted(
            List.of(
                new AgentEvent.Text("b1", "So far"), new AgentEvent.Approval("r1", List.of("c1"))));
    assertThat(port.summarize(Path.of("/p"), "sum it up")).isEqualTo("So far");
    assertThat(port.stopped).isEqualTo(port.forgotten);
  }

  @Test
  void nothingWrittenIsAFailureThatSaysWhy() {
    var port = new Scripted(List.of(new AgentEvent.Finished("rate limited", false)));
    assertThatThrownBy(() -> port.summarize(Path.of("/p"), "sum it up"))
        .isInstanceOf(IOException.class)
        .hasMessage("rate limited");
    assertThat(port.forgotten).hasSize(1);
  }
}
