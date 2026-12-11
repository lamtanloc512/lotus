package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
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
import lotus.studio.domain.agent.ProjectSessions;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.window.WindowMessage;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.agent.SessionStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The Agent view's sidebar (ADR 0114), headless: a New Session button, and under the open folder's
 * project its sessions, open and kept, each with its age, the one shown selected, the latest eight
 * and then Show more; pressing one shows it, and one kept on disk opens with its transcript.
 */
@QuarkusTest
class StudioSidebarSessionsTest {

  private static final long HOUR = 3_600_000L;

  @Inject StudioHome home;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path project;

  @BeforeEach
  void folders() throws IOException {
    wipe(home.root());
    project = Files.createTempDirectory("studio-sidebar").toRealPath();
  }

  @AfterEach
  void clean() throws IOException {
    wipe(project);
  }

  private static void wipe(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** Session {@code id}, asked {@code request} and answered, kept {@code ago} before now. */
  private void keep(String id, String request, long ago) throws IOException {
    var session = Session.start(id, Session.Mode.ASK).ask(request);
    session = Session.apply(session, new AgentEvent.Text("b1", "Done with " + request));
    session = Session.apply(session, new AgentEvent.Finished("", false));
    var clock = InstantSource.fixed(Instant.ofEpochMilli(System.currentTimeMillis() - ago));
    new SessionStore(home, clock).save(Optional.of(project), id, session);
  }

  /** Studio on {@link #project}, in the Agent view. */
  private Headless<Studio, Message> start() {
    return Headless.start(
            programs.get(), Size.of(1400, 900), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle()
        .send(new WindowMessage.ShowAgent())
        .settle();
  }

  @Test
  void theSidebarListsTheFoldersSessionsWithTheirAgesAndTheShownOneSelected() throws IOException {
    keep("s3", "Fix the flaky test", 3 * HOUR);
    keep("s4", "Rename the config keys", 2 * 24 * HOUR);

    var app = start();

    var dump = app.dump();
    assertThat(dump)
        .contains("text \"New Session\"")
        .contains("text \"Projects\"")
        .contains("text \"" + project.getFileName() + "\"")
        .contains("text \"Fix the flaky test\"")
        .contains("text \"3h\"")
        .contains("text \"Rename the config keys\"")
        .contains("text \"2d\"");
    assertThat(selected(app)).containsExactly(app.state().agent().session().title());
  }

  @Test
  void newSessionStartsOneAndARowShowsAnotherAgain() throws IOException {
    keep("s3", "Fix the flaky test", 3 * HOUR);
    var app = start();
    int before = app.state().agent().sessions().size();

    app.press("New Session").settle();

    var a = app.state().agent();
    assertThat(a.sessions()).hasSize(before + 1);
    assertThat(a.session().items()).isEmpty();
    assertThat(selected(app)).containsExactly(a.session().title());

    app.press("Fix the flaky test").settle();

    assertThat(app.state().agent().session().id()).isEqualTo("s3");
    assertThat(selected(app)).containsExactly("Fix the flaky test");
  }

  @Test
  void aProjectShowsItsLatestSessionsAndAKeptOneOpensWhenPressed() throws IOException {
    for (int i = 1; i <= ProjectSessions.SHOWN + 2; i++) {
      keep("s" + (10 + i), "Job " + i, (20 - i) * HOUR);
    }
    var app = start();
    var newest = "s" + (10 + ProjectSessions.SHOWN + 2);
    app.send(new AgentMessage.Restore(Optional.of(project), List.of(newest), 0, Map.of())).settle();
    assertThat(app.state().agent().sessions()).hasSize(1);
    assertThat(app.dump())
        .contains("text \"Job " + (ProjectSessions.SHOWN + 2) + "\"")
        .contains("text \"Job 3\"")
        .doesNotContain("text \"Job 2\"")
        .doesNotContain("text \"Job 1\"")
        .contains("text \"Show more\"");

    app.press("Show more").settle();
    assertThat(app.dump()).contains("text \"Job 1\"").contains("text \"Show less\"");

    app.press("Job 1").settle();

    var a = app.state().agent();
    assertThat(a.session().id()).isEqualTo("s11");
    assertThat(a.session().items()).contains(new Session.User("Job 1"));
    assertThat(a.sessions()).hasSize(2);
    assertThat(selected(app)).containsExactly("Job 1");
  }

  /** The titles of the session rows drawn on a fill: at rest, only the selected one has one. */
  private static List<String> selected(Headless<Studio, Message> app) {
    var lines = app.dump().lines().toList();
    var out = new ArrayList<String>();
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i).contains("key=session:") && lines.get(i).contains(" background=#")) {
        for (int j = i + 1; j < lines.size(); j++) {
          var title = Pattern.compile("text \"([^\"]*)\"").matcher(lines.get(j));
          if (title.find()) {
            out.add(title.group(1));
            break;
          }
        }
      }
    }
    return out;
  }
}
