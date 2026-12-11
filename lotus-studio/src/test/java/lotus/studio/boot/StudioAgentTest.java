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
import lotus.api.Anchor;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.agent.AgentHandler;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.agent.AgentMessage;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.menus.ContextMenu;
import lotus.studio.domain.menus.MenuMessage;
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
  void theComposerSendsButAFolderIsNeededFirst() {
    var app = start();
    assertThat(app.dump())
        .contains("Agent")
        .contains("Set up a model or a key in Settings › AI to start.");

    app =
        app.send(new AgentMessage.Draft("rename the field")).send(new AgentMessage.Send()).settle();

    assertThat(app.state().notice()).isEqualTo(AgentHandler.NO_FOLDER);
    assertThat(app.state().agent().draft()).isEqualTo("rename the field");
    assertThat(app.state().agent().session().items()).isEmpty();
  }

  @Test
  void whatTheAgentReportsShowsInTheTranscript() {
    var app = start();
    app = app.send(new AgentMessage.Event("s1", new AgentEvent.Text("b1", "Done."))).settle();
    app = app.send(new AgentMessage.Event("s1", new AgentEvent.Finished("", false))).settle();

    assertThat(app.dump()).contains("Done.");
    assertThat(app.state().agent().session().busy()).isFalse();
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

  @Test
  void thePlusMenuMentionsTheOpenFileAndSaysWhenItHasNoProblems() throws IOException {
    var project = Files.createTempDirectory("plus");
    var file = Files.createDirectories(project.resolve("src")).resolve("A.java");
    Files.writeString(file, "class A {}\n");
    try {
      var app =
          start()
              .send(new FilesMessage.Open(project))
              .settle()
              .send(new EditorMessage.Open(file))
              .settle()
              .send(new MenuMessage.Show(new ContextMenu.Plus(), new Anchor(500, 400, 1000, 700)))
              .settle();
      assertThat(app.dump()).contains("Mention the open file").contains("New session");

      app = app.send(new AgentMessage.MentionOpenFile()).settle();
      assertThat(app.state().agent().draft()).isEqualTo("@src/A.java ");

      app = app.send(new AgentMessage.MentionProblems()).settle();
      assertThat(app.state().notice()).isEqualTo(AgentHandler.NO_PROBLEMS);
      assertThat(app.state().agent().draft()).isEqualTo("@src/A.java ");
    } finally {
      try (var walk = Files.walk(project)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  @Test
  void theRingSaysHowFullTheWindowIsAndOpensTheUsageMenu() {
    var app = start();
    app =
        app.send(new AgentMessage.Event("s1", new AgentEvent.Usage(250_000, 0, 0, 1_000_000)))
            .settle()
            .send(new MenuMessage.Show(new ContextMenu.Usage(), new Anchor(500, 400, 1000, 700)))
            .settle();
    assertThat(app.dump()).contains("250K of 1M tokens").contains("25% used");
  }
}
