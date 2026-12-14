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
import lotus.studio.application.Inbox;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.lsp.Decorations;
import lotus.studio.domain.lsp.Lsp;
import lotus.studio.domain.settings.SettingsMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Inlay hints and semantic colours from a language server in Studio's editor, headless, with {@link
 * FakeLanguages} scripting the server (ADR 0139): once the text rests they are asked and drawn, an
 * edit carries them until the next answer, a kind switched off is not drawn, and with both settings
 * off nothing is asked or drawn.
 */
@QuarkusTest
class StudioDecorTest {

  private static final String MAIN = "class Main {\n  void f(int x) { f(x); }\n}\n";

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
    servers.decor(
        List.of(
            new Lsp.Hint(new Lsp.Pos(1, 20), "x:", Lsp.HintKind.PARAMETER, false, true),
            new Lsp.Hint(new Lsp.Pos(1, 14), ": int", Lsp.HintKind.TYPE, false, false)),
        List.of(
            new Lsp.Token(1, 7, 1, "method", List.of()),
            new Lsp.Token(1, 13, 1, "parameter", List.of())));
    project = Files.createTempDirectory("studio-decor").toRealPath();
    main = project.resolve("Main.java");
    Files.writeString(main, MAIN);
    inbox.drain();
  }

  @AfterEach
  void clean() throws IOException {
    StudioLspTest.delete(project);
  }

  private Headless<Studio, Message> opened() throws Exception {
    var app =
        Headless.start(programs.get(), Size.of(1200, 800), TextMeasurer.monospace(), Platform.MAC)
            .settle()
            .send(new FilesMessage.Open(project))
            .settle();
    servers.report(Lsp.Status.ready("java", "JDT LS"));
    until(app, s -> s.lsp().status().containsKey("java"));
    return app.send(new FilesMessage.Select(main)).settle();
  }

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

  private static Headless<Studio, Message> rest(Headless<Studio, Message> app) {
    return app.settle().advance(Decorations.REST).settle();
  }

  private Decorations.Entry entry(Headless<Studio, Message> app) {
    return app.state().lsp().decorations().of(main).orElseThrow();
  }

  @Test
  void hintsAndColoursAreAskedOnceTheTextRestsAndDrawn() throws Exception {
    var app = rest(opened()).frame();
    assertThat(servers.structure()).containsOnlyOnce("hints Main.java", "tokens Main.java");
    assertThat(entry(app).fresh()).isTrue();
    assertThat(app.dump()).contains("inlays=27:\": int\",33:\"x:\"");
    assertThat(entry(app).marks()).hasSize(2);
    assertThat(app.dump()).contains("paints=");
  }

  @Test
  void anEditCarriesThemUntilTheNextAnswer() throws Exception {
    var app = rest(opened()).frame();
    app.key("enter").settle().frame();
    var moved = entry(app);
    assertThat(moved.fresh()).isFalse();
    assertThat(moved.hints()).extracting(Decorations.Placed::at).containsExactly(28, 34);
    assertThat(app.dump()).contains("inlays=28:\": int\",34:\"x:\"");
    rest(app);
    assertThat(entry(app).fresh()).isTrue();
  }

  @Test
  void aKindSwitchedOffIsNotDrawn() throws Exception {
    var app = rest(opened());
    app.send(new SettingsMessage.Set("inlay_hints.show_type_hints", "false")).settle().frame();
    assertThat(app.dump()).contains("inlays=33:\"x:\"").doesNotContain(": int");
  }

  @Test
  void withBothSettingsOffNothingIsAskedOrDrawn() throws Exception {
    var app = opened();
    app.send(new SettingsMessage.Set("inlay_hints.enabled", "false"))
        .send(new SettingsMessage.Set("semantic_tokens.enabled", "false"))
        .settle();
    rest(app).advance(Decorations.RETRY).settle().frame();
    assertThat(servers.structure()).doesNotContain("hints Main.java", "tokens Main.java");
    assertThat(app.dump()).doesNotContain("inlays=").doesNotContain("paints=");
  }
}
