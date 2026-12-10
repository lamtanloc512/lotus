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
import java.util.Comparator;
import java.util.Optional;
import java.util.function.Predicate;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.editor.EditorMessage;
import lotus.studio.domain.editor.EditorRules;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.lsp.LspMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A Java project's External Libraries end to end (ADR 0100), headless, with {@link FakeLanguages}
 * as its Java server: once the server is ready, the JDK's sources and the class path's Maven jar
 * show; the jar opens as a folder of its sources jar; a type in it opens through the server's
 * source, read-only, and Save is refused; a file holding no type opens as a kept copy; a file of
 * the JDK opens through the server too.
 */
@QuarkusTest
class StudioJvmLibrariesTest {

  @Inject Instance<Program<Studio, Message>> programs;
  @Inject Inbox inbox;
  @Inject FakeLanguages servers;

  private Path project;
  private JvmProject jvm;

  @BeforeEach
  void make() throws IOException {
    servers.reset();
    project = Files.createTempDirectory("studio-jvm-project").toRealPath();
    Files.writeString(
        project.resolve("pom.xml"), "<project><artifactId>app</artifactId></project>");
    Files.createDirectories(project.resolve("src/main/java"));
    jvm = new JvmProject();
    jvm.serve(servers, project);
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    servers.reset();
    jvm.close();
    try (var walk = Files.walk(project)) {
      walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
    }
  }

  private Headless<Studio, Message> ready() {
    var app =
        Headless.start(programs.get(), Size.of(1000, 900), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle()
            .send(new LspMessage.Event(Lsp.Status.ready("java", "jdtls")))
            .settle();
    return app.advance(Duration.ofSeconds(1)).settle();
  }

  /** Runs the program, its commands and the clock until {@code done}, or fails after a while. */
  private void until(Headless<Studio, Message> app, Predicate<Studio> done) throws Exception {
    var deadline = Instant.now().plus(Duration.ofSeconds(10));
    while (!done.test(app.state()) && Instant.now().isBefore(deadline)) {
      for (var m : inbox.drain()) {
        app.send(m);
      }
      app.settle().advance(Duration.ofMillis(100)).settle();
      Thread.sleep(20);
    }
    assertThat(done.test(app.state())).as("reached in time").isTrue();
  }

  /** Clicks the row named {@code text} once it shows, long enough after the last click. */
  private void click(Headless<Studio, Message> app, String text) throws Exception {
    until(app, s -> app.dump().contains("text \"" + text + "\""));
    app.advance(Duration.ofSeconds(1)).settle().press(text).settle();
  }

  @Test
  void theJdkAndTheClassPathsJarsShowAndTheirFilesOpenReadOnly() throws Exception {
    var app = ready();
    until(app, s -> s.folder().facts().jdk().found().isPresent());
    click(app, "External Libraries");
    assertThat(app.dump()).contains("text \"JDK 25.0.1\"").contains("text \"Maven\"");
    click(app, "Maven");
    assertThat(app.dump())
        .contains("text \"" + JvmProject.GSON + "\"")
        .contains("text \"" + JvmProject.VERSION + "\"")
        .doesNotContain("text \"classes\"");
    click(app, JvmProject.GSON);
    assertThat(app.dump()).contains("text \"META-INF\"").contains("text \"com\"");
    click(app, "com");
    click(app, "google");
    click(app, "gson");
    click(app, "Gson.java");
    until(app, s -> s.editors().shown().equals(Optional.of(jvm.gsonCopy)));
    assertThat(EditorRules.readOnly(jvm.gsonCopy, app.state().folder().facts())).isTrue();
    app.send(new EditorMessage.Save()).settle();
    assertThat(app.state().toasts().shown())
        .anySatisfy(t -> assertThat(t.title()).isEqualTo("Gson.java is read-only"));

    click(app, "META-INF");
    click(app, "MANIFEST.MF");
    var manifest = jvm.keptIn.resolve("MANIFEST.MF");
    until(app, s -> s.editors().shown().equals(Optional.of(manifest)));
    assertThat(manifest).hasContent("Manifest-Version: 1.0");

    click(app, "JDK 25.0.1");
    click(app, "java.base");
    click(app, "java");
    click(app, "lang");
    click(app, "Object.java");
    until(app, s -> s.editors().shown().equals(Optional.of(jvm.objectCopy)));
  }

  @Test
  void noJavaServerMeansNoJdkAndNoJars() {
    servers.reset();
    var app = ready();
    assertThat(app.state().folder().facts().jdk().found()).isEmpty();
    assertThat(app.dump()).doesNotContain("text \"External Libraries\"");
  }
}
