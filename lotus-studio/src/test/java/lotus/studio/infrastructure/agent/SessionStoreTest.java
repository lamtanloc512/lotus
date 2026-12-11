package lotus.studio.infrastructure.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import lotus.agent.AgentEvent;
import lotus.agent.Session;
import lotus.agent.SessionCodec;
import lotus.api.Result;
import lotus.studio.domain.agent.SessionFile;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The sessions kept on the disk: one file each under Lotus Studio's folder, named by the folder the
 * session works in, which reads back the transcript that was written; a file listed says what it
 * holds, and one that cannot be read says so instead of failing the list; forgetting a session
 * deletes its file and nothing else; a session written twice reads as it was last written.
 */
class SessionStoreTest {

  private Path home;
  private Path root;
  private SessionStore store;

  @BeforeEach
  void make() throws IOException {
    home = Files.createTempDirectory("studio-session-store");
    root = Files.createTempDirectory("studio-session-project").toRealPath();
    store = new SessionStore(new StudioHome(home));
  }

  @AfterEach
  void clean() throws IOException {
    delete(home);
    delete(root);
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  /** A session that asked {@code request} and answered it. */
  private static Session session(String id, String request) {
    var s = Session.start(id, Session.Mode.ASK).ask(request);
    s = Session.apply(s, new AgentEvent.Text("b1", "Done with " + request));
    return Session.apply(s, new AgentEvent.Finished("", false));
  }

  @Test
  void aSessionWrittenReadsBackWithItsTranscript() throws IOException {
    var session = session("s1", "rename the field");
    store.save(Optional.of(root), "s1", session);

    var read = store.load(Optional.of(root), "s1");
    assertThat(read.session()).isEqualTo(session);
    assertThat(read.root()).isEqualTo(root.toString());
    assertThat(read.saved()).isPositive();
  }

  @Test
  void aSessionWrittenAgainReadsAsItWasLastWritten() throws IOException {
    store.save(Optional.of(root), "s1", session("s1", "first"));
    var again = Session.apply(session("s1", "second"), new AgentEvent.Text("b2", "more"));
    store.save(Optional.of(root), "s1", again);

    assertThat(store.load(Optional.of(root), "s1").session()).isEqualTo(again);
    try (var files = Files.list(store.file(Optional.of(root), "s1").getParent())) {
      assertThat(files.toList()).hasSize(1);
    }
  }

  @Test
  void theFileIsTheCodecsText() throws IOException {
    var session = session("s2", "do it");
    store.save(Optional.of(root), "s2", session);

    var text = Files.readString(store.file(Optional.of(root), "s2"));
    assertThat(text).startsWith("lotus-session\t" + SessionCodec.VERSION + "\n");
    assertThat(SessionCodec.decode(text)).isEqualTo(Result.ok(store.load(Optional.of(root), "s2")));
  }

  @Test
  void aFoldersSessionsAreListedAndItsOthersAreNot() throws IOException {
    var other = Files.createTempDirectory("studio-session-other").toRealPath();
    try {
      store.save(Optional.of(root), "s1", session("s1", "first"));
      store.save(Optional.of(root), "s2", session("s2", "second"));
      store.save(Optional.of(other), "s9", session("s9", "elsewhere"));

      var listed = store.list(Optional.of(root));
      assertThat(listed).extracting(SessionFile::id).containsExactlyInAnyOrder("s1", "s2");
      assertThat(listed).allSatisfy(file -> assertThat(file.summary().isOk()).isTrue());
      assertThat(listed).allSatisfy(file -> assertThat(file.saved()).isPositive());
      assertThat(store.list(Optional.empty())).isEmpty();
    } finally {
      delete(other);
    }
  }

  @Test
  void aFileThatCannotBeReadIsListedWithWhyAndFailsToLoad() throws IOException {
    store.save(Optional.of(root), "s1", session("s1", "first"));
    Files.writeString(store.file(Optional.of(root), "s3"), "not a session file\n");

    var listed = store.list(Optional.of(root));
    var damaged = listed.stream().filter(file -> !file.summary().isOk()).toList();
    assertThat(damaged).extracting(SessionFile::id).containsExactly("s3");
    assertThat(damaged.getFirst().saved()).isZero();
    assertThatThrownBy(() -> store.load(Optional.of(root), "s3"))
        .isInstanceOf(IOException.class)
        .hasMessageContaining("line");
    assertThatThrownBy(() -> store.load(Optional.of(root), "gone")).isInstanceOf(IOException.class);
  }

  @Test
  void forgettingASessionDeletesItsFileAndNoOther() throws IOException {
    store.save(Optional.of(root), "s1", session("s1", "first"));
    store.save(Optional.of(root), "s2", session("s2", "second"));

    store.forget(Optional.of(root), "s1");

    assertThat(store.list(Optional.of(root))).extracting(SessionFile::id).containsExactly("s2");
    assertThatThrownBy(() -> store.load(Optional.of(root), "s1")).isInstanceOf(IOException.class);
    store.forget(Optional.of(root), "s1");
    assertThat(store.list(Optional.of(root))).hasSize(1);
  }

  @Test
  void aSessionWithNothingAskedLeavesNoFileUntilItIsWritten() throws IOException {
    assertThat(store.list(Optional.of(root))).isEmpty();
    assertThatThrownBy(() -> store.load(Optional.of(root), "s1")).isInstanceOf(IOException.class);
  }

  /** The hooks' transcript path: a kept session is found by the name the engine keeps it under. */
  @Test
  void aKeptSessionIsFoundByTheNameTheEngineKeepsItUnder() throws IOException {
    store.save(Optional.of(root), "s1", session("s1", "first"));
    assertThat(store.transcript(SettingsAgent.key(root, "s1")))
        .contains(store.file(Optional.of(root), "s1"));
    assertThat(store.transcript(SettingsAgent.key(root, "s2"))).isEmpty();
    assertThat(store.transcript("s1")).isEmpty();
    assertThat(store.transcript(root + "/..")).isEmpty();
  }
}
