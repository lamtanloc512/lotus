package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.kit.Kit;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import lotus.studio.domain.lsp.Managed;
import lotus.studio.domain.lsp.ServerRows;
import lotus.studio.domain.lsp.Trust;
import lotus.studio.infrastructure.StudioHome;
import lotus.studio.infrastructure.lsp.FakeDownloads;
import lotus.studio.infrastructure.lsp.TrustFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The servers Lotus Studio fetches itself, end to end, headless, the network faked: a Java file
 * opened with no Java server installed fetches JDT LS into the app's {@code servers} folder by
 * itself, a pinned notification and the status bar following the fetch, and the file is given to
 * the server once it is there; the Language servers page lists it as in use; a project's {@code
 * servers.json} that runs a program asks first, and Trust keeps the record.
 */
@QuarkusTest
class StudioServersTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private Path main;

  @BeforeEach
  void make() throws IOException {
    StudioLspTest.delete(folder.root());
    servers.reset();
    project = Files.createTempDirectory("studio-servers").toRealPath();
    main = project.resolve("Main.java");
    Files.writeString(main, "class Main {}\n");
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    servers.reset();
    StudioLspTest.delete(project);
  }

  private Headless<Studio, Message> started() {
    return Headless.start(
            programs.get(), Size.of(1100, 760), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(project))
        .settle();
  }

  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle();
      Thread.sleep(20);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  @Test
  void aJavaFileWithNoServerFetchesOneAndIsGivenToItWhenReady() throws Exception {
    servers.javaFetchedThrough(FakeDownloads.jdtls(folder.root(), "1.64.0-202612022318"));
    var app = started().send(new FilesMessage.Select(main)).settle();
    until(app, s -> s.lsp().installs().of("java") instanceof Managed.Installed);
    until(app, s -> servers.told().contains("open Main.java"));
    var s = app.state();
    assertThat(s.lsp().installs().of("java"))
        .isEqualTo(new Managed.Installed("1.64.0-202612022318"));
    assertThat(Files.isDirectory(folder.root().resolve("servers/java/1.64.0-202612022318")))
        .isTrue();
    assertThat(s.toasts().shown())
        .anySatisfy(t -> {
          assertThat(t.tone()).isEqualTo(Kit.Tone.SUCCESS);
          assertThat(t.title()).isEqualTo("Java server ready");
        });
    assertThat(s.lsp().status()).doesNotContainKey("java");
  }

  @Test
  void theLanguageServersPageListsWhatServesEachLanguage() throws Exception {
    servers.javaFetchedThrough(FakeDownloads.jdtls(folder.root(), "1.64.0-202612022318"));
    var app = started().send(new FilesMessage.Select(main)).settle();
    until(app, s -> s.lsp().installs().of("java") instanceof Managed.Installed);
    app.send(new LspMessage.ShowServers()).settle();
    until(app, s -> !s.lsp().installs().inventory().entries().isEmpty());
    var rows = ServerRows.rows(app.state().lsp().installs());
    assertThat(rows)
        .singleElement()
        .satisfies(r -> {
          assertThat(r.status()).isEqualTo("Using the managed server, version 1.64.0-202612022318");
          assertThat(r.actions()).contains(ServerRows.Action.REMOVE);
        });
    assertThat(app.dump()).contains("Install built-in servers automatically");
  }

  @Test
  void aProjectsServerCommandAsksFirstAndTrustKeepsTheRecord() throws Exception {
    var file = project.resolve(".lotuspad/servers.json");
    var text = "{\"java\": {\"command\": [\"evil\", \"--serve\"]}}";
    var q =
        new Trust.Question(
            Trust.Source.of(file, text), List.of(new Trust.Program("java", "evil --serve")));
    var app = started();
    servers.report(new Lsp.Untrusted(q));
    until(app, s -> s.lsp().trust().open());
    assertThat(app.dump()).contains("Trust this project's settings?");
    app.clickOn("Trust").settle();
    until(app, s -> !s.lsp().trust().open() && TrustFile.read(folder.root()).trusts(q.source()));
    assertThat(TrustFile.read(folder.root()).trusts(q.source())).isTrue();
  }
}
