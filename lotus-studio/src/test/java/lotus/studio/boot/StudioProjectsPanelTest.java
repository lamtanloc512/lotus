package lotus.studio.boot;

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Optional;
import lotus.api.Platform;
import lotus.api.Program;
import lotus.core.Headless;
import lotus.core.Size;
import lotus.core.TextMeasurer;
import lotus.studio.domain.Message;
import lotus.studio.domain.Studio;
import lotus.studio.domain.files.FilesMessage;
import lotus.studio.domain.files.Panel;
import lotus.studio.domain.files.PanelMessage;
import lotus.studio.infrastructure.StudioHome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The folder panel's two parts end to end: Working Project, whose tree folds at its root, and Other
 * Projects, the projects kept besides the open one, each opened by a press; either part folds by
 * its heading, and revealing a file opens what hides it.
 */
@QuarkusTest
class StudioProjectsPanelTest {

  @Inject StudioHome folder;
  @Inject Instance<Program<Studio, Message>> programs;

  private Path alpha;
  private Path beta;

  @BeforeEach
  void make() throws IOException {
    delete(folder.root());
    alpha = Files.createTempDirectory("alpha").toRealPath();
    beta = Files.createTempDirectory("beta").toRealPath();
    Files.writeString(alpha.resolve("Alpha.java"), "class Alpha {}\n");
    Files.writeString(beta.resolve("Beta.java"), "class Beta {}\n");
  }

  @AfterEach
  void clean() throws IOException {
    delete(alpha);
    delete(beta);
  }

  private static void delete(Path dir) throws IOException {
    if (Files.exists(dir)) {
      try (var walk = Files.walk(dir)) {
        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }

  private Headless<Studio, Message> bothKnownAlphaOpen() {
    return Headless.start(
            programs.get(), Size.of(1000, 700), TextMeasurer.monospace(), Platform.MAC)
        .settle()
        .send(new FilesMessage.Open(beta))
        .settle()
        .send(new FilesMessage.Open(alpha))
        .settle();
  }

  @Test
  void theOtherProjectsListTheOnesBesidesTheOpenOneAndAPressOpensOne() {
    var app = bothKnownAlphaOpen();
    var dump = app.dump();
    assertThat(dump).contains("WORKING PROJECT", "OTHER PROJECTS", "Alpha.java");
    assertThat(app.state().pickers().projects()).contains(alpha, beta);
    app.press(beta.getFileName().toString()).settle();
    assertThat(app.state().folder().root()).contains(beta);
    assertThat(app.dump()).contains("Beta.java").contains(alpha.getFileName().toString());
  }

  @Test
  void eachPartFoldsByItsHeading() {
    var app = bothKnownAlphaOpen();
    app.press("WORKING PROJECT").settle();
    assertThat(app.state().folder().panel().sections().working()).isFalse();
    assertThat(app.dump()).doesNotContain("Alpha.java").contains("OTHER PROJECTS");
    app.press("OTHER PROJECTS").settle();
    assertThat(app.dump()).doesNotContain(beta.getFileName().toString());
    app.press("WORKING PROJECT").press("OTHER PROJECTS").settle();
    assertThat(app.dump()).contains("Alpha.java", beta.getFileName().toString());
  }

  @Test
  void theRootRowFoldsTheTreeAndRevealingAFileOpensItAgain() {
    var app = bothKnownAlphaOpen();
    app.send(new PanelMessage.Fold(Panel.Section.ROOT)).settle();
    assertThat(app.state().folder().rows()).hasSize(1);
    assertThat(app.state().folder().rows().getFirst().open()).isFalse();
    assertThat(app.dump()).doesNotContain("Alpha.java");
    app.send(new PanelMessage.RevealInPanel(alpha.resolve("Alpha.java"))).settle();
    assertThat(app.state().folder().panel().sections().root()).isTrue();
    assertThat(app.state().folder().selected()).isEqualTo(Optional.of(alpha.resolve("Alpha.java")));
    assertThat(app.dump()).contains("Alpha.java");
  }
}
