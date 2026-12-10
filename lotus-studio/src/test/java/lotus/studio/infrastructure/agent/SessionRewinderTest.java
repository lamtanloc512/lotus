package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.studio.application.agent.RewindSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Putting a reverted session's files back: the agent's text goes back to what was before, a user's
 * later edit that does not meet the agent's is kept, one that does is left alone, a file the
 * session made is deleted, nothing is written outside the folder, and the engine forgets the
 * conversation.
 */
class SessionRewinderTest {

  @TempDir Path root;

  private final List<String> forgotten = new ArrayList<>();

  private final SessionRewinder rewinder =
      new SessionRewinder(
          new AgentPort() {
            @Override
            public boolean ready() {
              return true;
            }

            @Override
            public void run(
                Path root,
                Session session,
                String request,
                Session.Mode mode,
                Consumer<AgentEvent> emit) {}

            @Override
            public void answer(
                Path root,
                String session,
                Map<String, Boolean> allowed,
                Session.Mode mode,
                Consumer<AgentEvent> emit) {}

            @Override
            public void stop(String session) {}

            @Override
            public void forget(Path root, String session) {
              forgotten.add(session);
            }
          });

  private void write(String path, String text) throws IOException {
    Files.writeString(root.resolve(path), text);
  }

  private String read(String path) throws IOException {
    return Files.readString(root.resolve(path));
  }

  @Test
  void theAgentsTextGoesBackToWhatWasBefore() throws IOException {
    write("A.java", "agent\n");
    var done =
        rewinder.perform(
            new RewindSession(
                root, "s1", List.of(new Session.Restore("A.java", "agent\n", "old\n"))));

    assertThat(read("A.java")).isEqualTo("old\n");
    assertThat(done.restored()).containsExactly("A.java");
    assertThat(forgotten).containsExactly("s1");
  }

  @Test
  void aLaterEditApartFromTheAgentsIsKept() throws IOException {
    write("A.java", "one\nTWO\nthree\nfour\nfive\nsix\nseven\nEIGHT\n");
    var restore =
        new Session.Restore(
            "A.java",
            "one\nTWO\nthree\nfour\nfive\nsix\nseven\neight\n",
            "one\ntwo\nthree\nfour\nfive\nsix\nseven\neight\n");
    var done = rewinder.perform(new RewindSession(root, "s1", List.of(restore)));

    assertThat(done.merged()).containsExactly("A.java");
    assertThat(read("A.java")).isEqualTo("one\ntwo\nthree\nfour\nfive\nsix\nseven\nEIGHT\n");
  }

  @Test
  void anEditThatMeetsTheAgentsIsLeftAlone() throws IOException {
    write("A.java", "mine\n");
    var done =
        rewinder.perform(
            new RewindSession(
                root, "s1", List.of(new Session.Restore("A.java", "agent\n", "old\n"))));

    assertThat(done.conflicts()).containsExactly("A.java");
    assertThat(read("A.java")).isEqualTo("mine\n");
  }

  @Test
  void aFileTheSessionMadeIsDeleted() throws IOException {
    write("New.java", "made\n");
    var done =
        rewinder.perform(
            new RewindSession(root, "s1", List.of(new Session.Restore("New.java", "made\n", ""))));

    assertThat(done.restored()).containsExactly("New.java");
    assertThat(root.resolve("New.java")).doesNotExist();
  }

  @Test
  void nothingIsWrittenOutsideTheFolder() throws IOException {
    var done =
        rewinder.perform(
            new RewindSession(
                root, "s1", List.of(new Session.Restore("../Out.java", "", "escaped\n"))));

    assertThat(done.conflicts()).containsExactly("../Out.java");
    assertThat(root.resolveSibling("Out.java")).doesNotExist();
  }
}
