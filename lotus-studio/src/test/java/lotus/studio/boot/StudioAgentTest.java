package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Comparator;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The agent's panel, headless: the composer sends what is typed, the transcript shows it, the
 * events a run reports fold in through {@link Session#apply}, and Stop ends the turn. The engine
 * that reports those events is not wired yet, so the test sends them as the inbox would.
 */
@QuarkusTest
class StudioAgentTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  @BeforeEach
  void empty() throws IOException {
    if (Files.exists(folder.root())) {
      try (var walk = Files.walk(folder.root())) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new AgentMessage.Show(true))
        .settle();
  }

  @Test
  void theComposerSendsWhatIsTypedAndTheAnswerShows() {
    var app = start();
    assertThat(app.dump()).contains("Agent");

    app = app.send(new AgentMessage.Draft("rename the field")).settle();
    app = app.send(new AgentMessage.Send()).settle();

    assertThat(app.state().agent().draft()).isEmpty();
    assertThat(app.state().agent().session().busy()).isTrue();
    assertThat(app.dump()).contains("rename the field");

    app = app.send(new AgentMessage.Event("s1", new AgentEvent.Text("b1", "Done."))).settle();
    app = app.send(new AgentMessage.Event("s1", new AgentEvent.Finished("", false))).settle();

    assertThat(app.dump()).contains("Done.");
    assertThat(app.state().agent().session().busy()).isFalse();
  }

  @Test
  void stopEndsTheTurnAndKeepsWhatWasSaid() {
    var app = start();
    app = app.send(new AgentMessage.Draft("build it")).send(new AgentMessage.Send()).settle();
    app = app.send(new AgentMessage.Event("s1", new AgentEvent.Text("b1", "Half"))).settle();
    app = app.send(new AgentMessage.Stop()).settle();

    assertThat(app.state().agent().session().busy()).isFalse();
    assertThat(app.dump()).contains("Half");
  }

  @Test
  void anEmptyRequestSendsNothing() {
    var after =
        start().send(new AgentMessage.Draft("   ")).send(new AgentMessage.Send()).settle().state();
    assertThat(after.agent().sessions().getFirst().items()).isEmpty();
    assertThat(after.agent().session().busy()).isFalse();
  }

  @Test
  void aNewSessionIsShownAndTheOldOneKeepsItsDraft() {
    var app = start();
    app = app.send(new AgentMessage.Draft("first")).send(new AgentMessage.NewSession()).settle();
    assertThat(app.state().agent().sessions()).hasSize(2);
    assertThat(app.state().agent().draft()).isEmpty();
    app = app.send(new AgentMessage.Draft("second")).settle();
    app =
        app.send(new AgentMessage.Select(app.state().agent().sessions().getFirst().id())).settle();
    assertThat(app.state().agent().draft()).isEqualTo("first");
  }
}
